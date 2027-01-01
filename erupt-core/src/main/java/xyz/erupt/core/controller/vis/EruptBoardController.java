package xyz.erupt.core.controller.vis;

import jakarta.transaction.Transactional;
import lombok.Getter;
import lombok.RequiredArgsConstructor;
import lombok.Setter;
import lombok.SneakyThrows;
import lombok.extern.slf4j.Slf4j;
import org.springframework.web.bind.annotation.*;
import xyz.erupt.annotation.Vis;
import xyz.erupt.annotation.fun.PowerObject;
import xyz.erupt.annotation.sub_field.EditType;
import xyz.erupt.core.annotation.EruptRouter;
import xyz.erupt.core.config.GsonFactory;
import xyz.erupt.core.constant.EruptRestPath;
import xyz.erupt.core.invoke.DataProcessorManager;
import xyz.erupt.core.invoke.FieldPowerInvoke;
import xyz.erupt.core.invoke.DataProxyInvoke;
import xyz.erupt.core.service.EruptCoreService;
import xyz.erupt.core.service.EruptService;
import xyz.erupt.core.service.EruptVisService;
import xyz.erupt.core.util.Erupts;
import xyz.erupt.core.util.ReflectUtil;
import xyz.erupt.core.view.EruptFieldModel;
import xyz.erupt.core.view.EruptModel;
import xyz.erupt.core.view.R;

import java.lang.reflect.Field;

/**
 * Board view
 *
 * @order 13
 * @apiNote Writes made from the board (kanban) view.
 *
 * @author YuePeng
 * date 2025/11/15 00:25
 */
@Slf4j
@RestController
@RequestMapping(EruptRestPath.ERUPT_DATA_MODIFY + "/board")
@RequiredArgsConstructor
public class EruptBoardController {

    private final EruptVisService eruptVisService;

    private final EruptService eruptService;

    /**
     * Move a card to another column or swimlane.
     *
     * @apiNote Sets @BoardView.groupField (and swimlaneField when swimlaneChanged) on the record and saves it through the DataProxy update hooks.
     * @param erupt Simple class name of the @Erupt model
     * @param command Card and target column/swimlane
     * @return ok when saved
     */
    @PostMapping("/{erupt}/update_group")
    @EruptRouter(verifyType = EruptRouter.VerifyType.ERUPT, power = EruptRouter.Power.EDIT,
            resolve = EruptRouter.Resolve.VIS_BOARD_GROUP)
    @Transactional
    @SneakyThrows
    public R<Void> updateGroup(@PathVariable("erupt") String erupt, @RequestBody VisBoardGroupCommand command) {
        EruptModel eruptModel = EruptCoreService.getErupt(erupt);
        Erupts.powerLegal(eruptModel, PowerObject::isEdit);
        Vis vis = eruptVisService.find(eruptModel, command.getVisCode()).orElse(null);
        if (null == vis || vis.type() != Vis.Type.BOARD) return R.ok();
        FieldPowerInvoke.requireWritable(eruptModel.getEruptName(), vis.boardView().groupField(), command.isSwimlaneChanged() ? vis.boardView().swimlaneField() : null);
        eruptService.verifyIdPermissions(eruptModel, String.valueOf(command.getPk()));
        Object obj = DataProcessorManager.getEruptDataProcessor(eruptModel.getClazz()).findDataById(eruptModel, command.getPk());
        this.assign(eruptModel, obj, vis.boardView().groupField(), command.getGroupValue());
        // a card dropped into another swimlane changes the second grouping as well
        if (command.isSwimlaneChanged() && !vis.boardView().swimlaneField().isEmpty()) {
            this.assign(eruptModel, obj, vis.boardView().swimlaneField(), command.getSwimlaneValue());
        }
        DataProxyInvoke.invoke(eruptModel, (dataProxy -> dataProxy.beforeUpdate(obj)));
        DataProcessorManager.getEruptDataProcessor(eruptModel.getClazz()).editData(eruptModel, obj);
        DataProxyInvoke.invoke(eruptModel, (dataProxy -> dataProxy.afterUpdate(obj)));
        return R.ok();
    }

    /**
     * Write a raw board value onto the entity; reference fields get the referenced entity
     * looked up by id so JPA can persist the association, others the value as their type:
     * an enum or a number comes as the text of its option.
     */
    @SneakyThrows
    private void assign(EruptModel eruptModel, Object obj, String fieldName, Object value) {
        Field field = ReflectUtil.findClassField(obj.getClass(), fieldName);
        EruptFieldModel fieldModel = eruptModel.getEruptFieldMap().get(fieldName);
        if (null != fieldModel && null != value) {
            EditType editType = fieldModel.getEruptField().edit().type();
            if (editType == EditType.REFERENCE_TREE || editType == EditType.REFERENCE_TABLE) {
                EruptModel refModel = EruptCoreService.getErupt(fieldModel.getFieldReturnName());
                value = DataProcessorManager.getEruptDataProcessor(refModel.getClazz()).findDataById(refModel, value);
            } else {
                value = GsonFactory.getGson().fromJson(GsonFactory.getGson().toJsonTree(value), field.getGenericType());
            }
        }
        field.set(obj, value);
    }

    @Getter
    @Setter
    public static class VisBoardGroupCommand {

        /** Code of the @Vis board view */
        private String visCode;

        /** Primary key of the card */
        private Object pk;

        /** New value of @BoardView.groupField */
        private Object groupValue;

        /** New value of @BoardView.swimlaneField */
        private Object swimlaneValue;

        /** Whether the swimlane changed too */
        private boolean swimlaneChanged;

    }

}
