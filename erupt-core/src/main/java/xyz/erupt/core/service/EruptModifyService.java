package xyz.erupt.core.service;

import xyz.erupt.core.scope.EruptScopeService;
import com.google.gson.JsonObject;
import xyz.erupt.core.i18n.I18nTranslate;
import xyz.erupt.core.view.EruptFieldModel;
import com.google.gson.JsonElement;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.transaction.Transactional;
import lombok.RequiredArgsConstructor;
import lombok.SneakyThrows;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.springframework.beans.BeanUtils;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import xyz.erupt.annotation.fun.FieldPowerHandler;
import xyz.erupt.annotation.constant.SceneEnum;
import xyz.erupt.annotation.sub_erupt.LinkTree;
import xyz.erupt.core.config.GsonFactory;
import xyz.erupt.core.constant.EruptConst;
import xyz.erupt.core.context.MetaContext;
import xyz.erupt.core.context.OldEntityTL;
import xyz.erupt.core.event.EruptAddEvent;
import xyz.erupt.core.event.EruptDeleteEvent;
import xyz.erupt.core.event.EruptEditEvent;
import xyz.erupt.core.exception.EruptApiErrorTip;
import xyz.erupt.core.exception.EruptWebApiRuntimeException;
import xyz.erupt.core.extend.ExtendDataService;
import xyz.erupt.core.invoke.DataProcessorManager;
import xyz.erupt.core.invoke.DataProxyInvoke;
import xyz.erupt.core.invoke.EruptRemoteRouterManager;
import xyz.erupt.core.util.EruptSpringUtil;
import xyz.erupt.core.util.EruptValueValidator;
import xyz.erupt.core.util.EruptUtil;
import xyz.erupt.core.util.ReflectUtil;
import xyz.erupt.core.util.TypeUtil;
import xyz.erupt.core.view.EruptModel;
import xyz.erupt.core.view.R;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;

/**
 * @author YuePeng
 * date 2024/12/12 21:09
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class EruptModifyService {

    private final EruptService eruptService;

    private final HttpServletRequest request;

    private final ApplicationEventPublisher applicationEventPublisher;

    private final EruptTreeLevelService eruptTreeLevelService;

    private final EruptScopeService eruptScopeService;

    @SneakyThrows
    public Object eruptInsertDataProcess(EruptModel eruptModel, JsonObject data) {
        eruptScopeService.bind(eruptModel, data);
        Map<String, Object> extraData = new HashMap<>();
        if (EruptSpringUtil.isMvcContext()) {
            this.setLinkValue(eruptModel, extraData);
            this.setDrillValue(eruptModel, extraData);
        }
        return EruptUtil.jsonToEruptEntity(eruptModel, data, extraData);
    }

    private void setLinkValue(EruptModel eruptModel, Map<String, Object> extraData) {
        LinkTree dependTree = eruptModel.getErupt().linkTree();
        if (StringUtils.isNotBlank(dependTree.field()) && dependTree.dependNode()) {
            String linkVal = request.getHeader("link");
            // Value will only be auto-injected for strong dependencies
            if (dependTree.dependNode()) {
                if (StringUtils.isBlank(linkVal)) {
                    throw new EruptWebApiRuntimeException("Place select tree node");
                } else {
                    String rm = ReflectUtil.findClassField(eruptModel.getClazz(), dependTree.field()).getType().getSimpleName();
                    JsonObject sub = new JsonObject();
                    sub.addProperty(EruptCoreService.getErupt(rm).getErupt().primaryKeyCol(), linkVal);
                    extraData.put(dependTree.field(), sub);
                }
            }
        }
    }

    private void setDrillValue(EruptModel eruptModel, Map<String, Object> extraData) {
        eruptService.drillProcess(eruptModel, (link, val) -> {
            String joinColumn = link.joinColumn();
            if (joinColumn.contains(EruptConst.DOT)) {
                String[] jc = joinColumn.split("\\.");
                JsonObject jo2 = new JsonObject();
                jo2.addProperty(jc[1], val.toString());
                extraData.put(jc[0], jo2);
            } else {
                extraData.put(joinColumn, val.toString());
            }
        });
    }

    public void modifyLog(EruptModel eruptModel, String action, String content) {
        log.info("ERUPT CURD | {} | {} | {} | {}", MetaContext.getUser().getName(), eruptModel.getEruptName(), action, content);
    }

    /**
     * @return pk
     */
    @SneakyThrows
    @Transactional
    public Object insertEruptData(EruptModel eruptModel, JsonObject data) {
        // erupt-cloud: forward to the owning node, which runs its own validation/DataProxy pipeline
        if (eruptModel.isRemote()) {
            return EruptRemoteRouterManager.get().insert(eruptModel.getEruptName(), data);
        }
        // Before validation, so a required field the scope fills is not reported missing
        eruptScopeService.bind(eruptModel, data);
        R<Void> validation = EruptUtil.validateEruptValue(eruptModel, data, FieldPowerHandler.Scene.ADD);
        if (!validation.isSuccess()) {
            throw new EruptApiErrorTip(validation);
        }
        EruptValueValidator.validate(eruptModel, data, null);
        Object obj = this.eruptInsertDataProcess(eruptModel, data);
        eruptTreeLevelService.verify(eruptModel, obj, true);
        DataProxyInvoke.invoke(eruptModel, (dataProxy -> dataProxy.beforeAdd(obj)));
        DataProcessorManager.getEruptDataProcessor(eruptModel.getClazz()).addData(eruptModel, obj);
        Object pk = ReflectUtil.findClassField(eruptModel.getClazz(), eruptModel.getErupt().primaryKeyCol()).get(obj);
        this.writeExtend(eruptModel, pk, EruptUtil.extendValues(eruptModel, data, SceneEnum.ADD));
        eruptService.verifyRowWritten(eruptModel, pk);
        DataProxyInvoke.invoke(eruptModel, (dataProxy -> dataProxy.afterAdd(obj)));
        applicationEventPublisher.publishEvent(new EruptAddEvent<>(eruptModel.getClazz(), obj));
        this.modifyLog(eruptModel, "ADD", EruptUtil.toMaskedJson(eruptModel, obj));
        return pk;
    }

    /**
     * Update a single field of one row — the write behind in-table cell editing.
     * <p>
     * The whole edit pipeline is reused (permission check, whole-row validation, DataProxy
     * before/after hooks, operate log, edit event); only the target field differs from the
     * stored row, so readonly, PASSWORD and collection semantics of {@link EruptUtil#dataTarget}
     * apply unchanged to every other field.
     */
    @SneakyThrows
    @Transactional
    public void updateEruptCell(EruptModel eruptModel, String id, String fieldName, JsonElement value) {
        EruptFieldModel fieldModel = eruptModel.getEruptFieldMap().get(fieldName);
        if (null == fieldModel || StringUtils.isBlank(fieldModel.getEruptField().edit().title())) {
            throw new EruptApiErrorTip(I18nTranslate.$translate("erupt.cell.not_editable") + ": " + fieldName, R.PromptWay.MESSAGE);
        }
        // the field may opt out even when its model allows cell editing
        if (!fieldModel.getEruptField().edit().cellEdit()) {
            throw new EruptApiErrorTip(I18nTranslate.$translate("erupt.cell.not_editable") + ": " + fieldName, R.PromptWay.MESSAGE);
        }
        // a cell writes exactly where the row form offers an enabled control, so a field the form
        // renders read-only is refused whatever allowChange says: that flag exists so a row
        // operation or handler can still set the value, not so a hand-built cell patch can
        if (fieldModel.getEruptField().edit().readonly().edit()) {
            throw new EruptApiErrorTip(I18nTranslate.$translate("erupt.cell.not_editable") + ": " + fieldName, R.PromptWay.MESSAGE);
        }
        // the scope owns a bound field: moving a row out of it is an edit no cell may make
        if (EruptScopeService.boundFields(eruptModel).contains(fieldName)) {
            throw new EruptApiErrorTip(I18nTranslate.$translate("erupt.cell.not_editable") + ": " + fieldName, R.PromptWay.MESSAGE);
        }
        if (eruptModel.isRemote()) {
            // the owning node runs its own validation / DataProxy pipeline
            JsonObject remote = new JsonObject();
            remote.addProperty(eruptModel.getErupt().primaryKeyCol(), id);
            remote.add(fieldName, value);
            EruptRemoteRouterManager.get().update(eruptModel.getEruptName(), remote);
            return;
        }
        eruptService.verifyIdPermissions(eruptModel, id);
        Field pkField = ReflectUtil.findClassField(eruptModel.getClazz(), eruptModel.getErupt().primaryKeyCol());
        Object old = DataProcessorManager.getEruptDataProcessor(eruptModel.getClazz())
                .findDataById(eruptModel, TypeUtil.typeStrConvertObject(id, pkField.getType()));
        if (null == old) {
            throw new EruptApiErrorTip(I18nTranslate.$translate("erupt.cell.row_not_exist") + ": " + id, R.PromptWay.MESSAGE);
        }
        // the stored row patched with the new value is validated as a whole, so a single cell runs
        // exactly the rules the edit form runs: every field's own rules, a @Dynamic rule that reads
        // another field, and DataProxy#validate against a complete entity
        JsonObject merged = GsonFactory.getGson().toJsonTree(old).getAsJsonObject();
        Object pk = pkField.get(old);
        // the fields added at runtime are not in the entity: the row is whole only with their stored values
        if (eruptModel.extended()) {
            ExtendDataService.of(eruptModel).ifPresent(it -> it.readExtend(eruptModel, pk)
                    .forEach((name, stored) -> merged.add(name, GsonFactory.getGson().toJsonTree(stored))));
        }
        merged.add(fieldName, value);
        R<Void> validation = EruptUtil.validateEruptValue(eruptModel, merged, FieldPowerHandler.Scene.EDIT);
        EruptValueValidator.validate(eruptModel, merged, old);
        if (!validation.isSuccess()) {
            throw new EruptApiErrorTip(validation);
        }
        if (fieldModel.isExtend()) {
            JsonObject cell = new JsonObject();
            cell.add(fieldName, value);
            this.writeExtend(eruptModel, pk, EruptUtil.extendValues(eruptModel, cell, SceneEnum.EDIT));
            this.modifyLog(eruptModel, "UPDATE", eruptModel.getErupt().primaryKeyCol() + "=" + id + " -> " + cell);
            return;
        }
        Object realOld = eruptModel.getClazz().getDeclaredConstructor().newInstance();
        // reflective copy: runtime-generated carrier classes (erupt-designer) have no accessors
        EruptUtil.copyEruptFields(eruptModel, old, realOld);
        String oldData;
        try {
            oldData = EruptUtil.toMaskedJson(eruptModel, realOld);
        } catch (Exception e) {
            oldData = GsonFactory.getGson().toJson(realOld);
        }
        OldEntityTL.set(oldData);
        // carrier holds the patched field only; every other field of the stored row is left as is
        Object data = eruptModel.getClazz().getDeclaredConstructor().newInstance();
        Field field = fieldModel.getField();
        field.setAccessible(true);
        field.set(data, value.isJsonNull() ? null
                : GsonFactory.getGson().fromJson(value, field.getGenericType()));
        Object obj = old;
        this.saveEdit(eruptModel, obj, () -> EruptUtil.dataTargetField(fieldModel, data, obj, SceneEnum.EDIT));
        eruptService.verifyRowWritten(eruptModel, id);
        JsonObject maskedCell = new JsonObject();
        maskedCell.add(fieldName, value);
        EruptUtil.maskPasswordFields(eruptModel, maskedCell);
        this.modifyLog(eruptModel, "UPDATE", oldData + " -> " + maskedCell);
        DataProxyInvoke.invoke(eruptModel, (dataProxy -> dataProxy.afterUpdate(obj)));
        applicationEventPublisher.publishEvent(new EruptEditEvent<>(eruptModel.getClazz(), obj, realOld));
    }

    /**
     * Set one field of several rows to the same value: the batch edit behind a multi-row selection.
     * <p>
     * Each row runs {@link #updateEruptCell}, so the field eligibility rules, the whole-row
     * validation, the row permission check and every DataProxy hook apply per row. The caller's
     * transaction makes the batch atomic: the first rejected row rolls back the rows before it,
     * and its message names the row.
     */
    @Transactional
    public void updateEruptCells(EruptModel eruptModel, List<String> ids, String fieldName, JsonElement value) {
        if (null == ids || ids.isEmpty()) {
            throw new EruptApiErrorTip(I18nTranslate.$translate("erupt.cell.row_not_exist"), R.PromptWay.MESSAGE);
        }
        for (String id : new LinkedHashSet<>(ids)) {
            this.updateEruptCell(eruptModel, id, fieldName, value);
        }
    }

    @Transactional
    public void updateEruptData(EruptModel eruptModel, JsonObject data) {
        this.updateEruptData(eruptModel, data, true);
    }

    // verifyIdPermissions false: the caller checked the row against the user who asked for the change
    // (an approved edit is applied in the approver's session, whose data scope is not the one that counts)
    @SneakyThrows
    @Transactional
    public void updateEruptData(EruptModel eruptModel, JsonObject data, boolean verifyIdPermissions) {
        if (eruptModel.isRemote()) {
            EruptRemoteRouterManager.get().update(eruptModel.getEruptName(), data);
            return;
        }
        eruptScopeService.bind(eruptModel, data);
        R<Void> validation = EruptUtil.validateEruptValue(eruptModel, data, FieldPowerHandler.Scene.EDIT);
        if (!validation.isSuccess()) {
            throw new EruptApiErrorTip(validation);
        }
        if (verifyIdPermissions) {
            eruptService.verifyIdPermissions(eruptModel, data.get(eruptModel.getErupt().primaryKeyCol()).getAsString());
        }
        Object o = GsonFactory.getGson().fromJson(data.toString(), eruptModel.getClazz());
        EruptUtil.clearObjectDefaultValueByJson(o, data);
        Object old = DataProcessorManager.getEruptDataProcessor(eruptModel.getClazz()).findDataById(eruptModel, ReflectUtil.findClassField(eruptModel.getClazz(), eruptModel.getErupt().primaryKeyCol()).get(o));
        EruptValueValidator.validate(eruptModel, data, old);
        Object realOld = eruptModel.getClazz().getDeclaredConstructor().newInstance();
        BeanUtils.copyProperties(old, realOld);
        String oldData;
        try {
            oldData = EruptUtil.toMaskedJson(eruptModel, realOld);
        } catch (Exception e) {
            oldData = GsonFactory.getGson().toJson(realOld);
        }
        OldEntityTL.set(oldData);
        Object obj = old;
        this.saveEdit(eruptModel, obj, () -> EruptUtil.dataTarget(eruptModel, o, obj, SceneEnum.EDIT));
        this.writeExtend(eruptModel, ReflectUtil.findClassField(eruptModel.getClazz(), eruptModel.getErupt().primaryKeyCol()).get(obj),
                EruptUtil.extendValues(eruptModel, data, SceneEnum.EDIT));
        if (verifyIdPermissions) {
            eruptService.verifyRowWritten(eruptModel, data.get(eruptModel.getErupt().primaryKeyCol()).getAsString());
        }
        // Mask PASSWORD fields on both sides so plaintext credentials never reach the log
        JsonObject maskedData = data.deepCopy();
        EruptUtil.maskPasswordFields(eruptModel, maskedData);
        this.modifyLog(eruptModel, "UPDATE", oldData + " -> " + maskedData);
        DataProxyInvoke.invoke(eruptModel, (dataProxy -> dataProxy.afterUpdate(obj)));
        applicationEventPublisher.publishEvent(new EruptEditEvent<>(eruptModel.getClazz(), obj, realOld));
    }

    // the values of the fields added to the model at runtime go to their columns once the row exists
    public void writeExtend(EruptModel eruptModel, Object pk, Map<String, Object> values) {
        if (values.isEmpty()) return;
        ExtendDataService.of(eruptModel).orElseThrow(() -> new UnsupportedOperationException("This store cannot hold added fields"))
                .writeExtend(eruptModel, pk, values);
    }

    // write the submitted values onto the loaded row, run beforeUpdate and save, inside the store's edit scope
    private void saveEdit(EruptModel eruptModel, Object obj, Runnable apply) {
        IEruptDataService dataService = DataProcessorManager.getEruptDataProcessor(eruptModel.getClazz());
        dataService.editScope(eruptModel, () -> {
            apply.run();
            eruptTreeLevelService.verify(eruptModel, obj, false);
            DataProxyInvoke.invoke(eruptModel, (dataProxy -> dataProxy.beforeUpdate(obj)));
            dataService.editData(eruptModel, obj);
        });
    }

    @SneakyThrows
    @Transactional
    public void dragSortEruptData(EruptModel eruptModel, Map<String, Object> sortData) {
        String sortField = eruptModel.getErupt().dragSort().field();
        if (StringUtils.isBlank(sortField)) {
            throw new EruptWebApiRuntimeException("dragSort is not enabled");
        }
        IEruptDataService dataService = DataProcessorManager.getEruptDataProcessor(eruptModel.getClazz());
        Field field = ReflectUtil.findClassField(eruptModel.getClazz(), sortField);
        eruptService.verifyIdPermissions(eruptModel, sortData.keySet());
        for (Map.Entry<String, Object> entry : sortData.entrySet()) {
            Object obj = dataService.findDataById(eruptModel, EruptUtil.toEruptId(eruptModel, entry.getKey()));
            field.set(obj, TypeUtil.typeStrConvertObject(entry.getValue(), field.getType()));
            dataService.editData(eruptModel, obj);
        }
        this.modifyLog(eruptModel, "SORT", sortData.toString());
    }

    @SneakyThrows
    @Transactional
    public void deleteEruptData(EruptModel eruptModel, List<Object> ids, boolean verifyIdPermissions) {
        if (eruptModel.isRemote()) {
            EruptRemoteRouterManager.get().delete(eruptModel.getEruptName(), ids);
            return;
        }
        List<Object> deletedObjs = new ArrayList<>();
        if (verifyIdPermissions) {
            eruptService.verifyIdPermissions(eruptModel, ids.stream().map(Object::toString).toList());
        }
        IEruptDataService dataService = DataProcessorManager.getEruptDataProcessor(eruptModel.getClazz());
        for (Object id : ids) {
            // Retrieve object data for use in DataProxy callbacks
            Object obj = dataService.findDataById(eruptModel, EruptUtil.toEruptId(eruptModel, id.toString()));
            DataProxyInvoke.invoke(eruptModel, (dataProxy -> dataProxy.beforeDelete(obj)));
            dataService.deleteData(eruptModel, obj);
            this.modifyLog(eruptModel, "DELETE", EruptUtil.toMaskedJson(eruptModel, obj));
            DataProxyInvoke.invoke(eruptModel, (dataProxy -> dataProxy.afterDelete(obj)));
            applicationEventPublisher.publishEvent(new EruptDeleteEvent<>(eruptModel.getClazz(), obj));
            deletedObjs.add(obj);
        }
        OldEntityTL.set(EruptUtil.toMaskedJson(eruptModel, deletedObjs.size() == 1 ? deletedObjs.get(0) : deletedObjs));
    }

}
