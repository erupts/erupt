package xyz.erupt.core.service;

import jakarta.annotation.Resource;
import org.apache.commons.lang3.StringUtils;
import org.springframework.stereotype.Service;
import xyz.erupt.annotation.constant.AnnotationConst;
import xyz.erupt.annotation.expr.Expr;
import xyz.erupt.annotation.query.Condition;
import xyz.erupt.annotation.query.Sort;
import xyz.erupt.annotation.sub_erupt.Filter;
import xyz.erupt.core.extend.ExtendDataService;
import xyz.erupt.core.invoke.DataProcessorManager;
import xyz.erupt.core.invoke.DataProxyInvoke;
import xyz.erupt.core.invoke.RowPowerInvoke;
import xyz.erupt.core.invoke.ExprInvoke;
import xyz.erupt.core.i18n.I18nTranslate;
import xyz.erupt.core.query.Column;
import xyz.erupt.core.query.EruptQuery;
import xyz.erupt.core.scope.EruptScopeService;
import xyz.erupt.core.util.DataHandlerUtil;
import xyz.erupt.core.util.EruptUtil;
import xyz.erupt.core.util.ReflectUtil;
import xyz.erupt.core.view.EruptModel;
import xyz.erupt.core.view.TreeModel;

import java.util.*;

@Service
public class PreEruptDataService {

    @Resource
    private I18nTranslate i18nTranslate;

    @Resource
    private EruptScopeService eruptScopeService;

    // get by pk
    public Map<String, Object> getEruptData(EruptModel eruptModel, String id, boolean valueMapping) {
        Object data = DataProcessorManager.getEruptDataProcessor(eruptModel.getClazz())
                .findDataById(eruptModel, EruptUtil.toEruptId(eruptModel, id));
        DataProxyInvoke.invoke(eruptModel, (dataProxy -> dataProxy.editBehavior(data)));
        return this.withExtend(eruptModel, data, EruptUtil.generateEruptDataMap(eruptModel, data, valueMapping));
    }

    // the record's map with the values of the fields added to its model at runtime
    @lombok.SneakyThrows
    private Map<String, Object> withExtend(EruptModel eruptModel, Object data, Map<String, Object> map) {
        if (null == data || !eruptModel.extended()) return map;
        Object pk = ReflectUtil.findFieldChain(eruptModel.getErupt().primaryKeyCol(), data);
        if (null == pk) return map;
        EruptUtil.putExtendValues(eruptModel, ExtendDataService.of(eruptModel).map(it -> it.readExtend(eruptModel, pk)).orElse(Map.of()), map);
        return map;
    }

    // get by several pks: one read of the store for all of them where it can (IEruptDataService.findDataByIds)
    public List<Map<String, Object>> getEruptData(EruptModel eruptModel, Collection<String> ids, boolean valueMapping) {
        List<Map<String, Object>> list = new ArrayList<>();
        for (Object data : DataProcessorManager.getEruptDataProcessor(eruptModel.getClazz())
                .findDataByIds(eruptModel, ids.stream().map(id -> EruptUtil.toEruptId(eruptModel, id)).toList())) {
            DataProxyInvoke.invoke(eruptModel, (dataProxy -> dataProxy.editBehavior(data)));
            list.add(this.withExtend(eruptModel, data, EruptUtil.generateEruptDataMap(eruptModel, data, valueMapping)));
        }
        return list;
    }

    public Object getEruptById(EruptModel eruptModel, String id) {
        return DataProcessorManager.getEruptDataProcessor(eruptModel.getClazz())
                .findDataById(eruptModel, EruptUtil.toEruptId(eruptModel, id));
    }

    /**
     * Generate the tree structure based on the elements
     *
     * @param eruptModel eruptModel
     * @param id         id
     * @param label      label
     * @param pid        parent id
     * @param query      query object
     * @return tree object
     */
    public Collection<TreeModel> geneTree(EruptModel eruptModel, String id, String label, String pid, Expr rootId, EruptQuery query) {
        List<Column> columns = new ArrayList<>();
        columns.add(new Column(id, AnnotationConst.ID));
        columns.add(new Column(label, AnnotationConst.LABEL));
        if (!AnnotationConst.EMPTY_STR.equals(pid)) {
            columns.add(new Column(pid, AnnotationConst.PID));
        }
        // a tree is picked from, so it stays inside the page's scope; createColumnQuery itself does not,
        // as the level check has to see the parents of every scope
        List<Condition> conditions = new ArrayList<>(Optional.ofNullable(query.getConditions()).orElseGet(List::of));
        conditions.addAll(eruptScopeService.offered(eruptModel));
        query.setConditions(conditions);
        Collection<Map<String, Object>> result = this.createColumnQuery(eruptModel, columns, query);
        String root = ExprInvoke.getExpr(rootId);
        List<TreeModel> treeModels = new ArrayList<>();
        result.forEach(it -> treeModels.add(new TreeModel(
                it.get(AnnotationConst.ID), it.get(AnnotationConst.LABEL), it.get(AnnotationConst.PID), root
        )));
        this.translateLabels(eruptModel, treeModels);
        if (StringUtils.isBlank(pid)) {
            return treeModels;
        } else {
            return DataHandlerUtil.quoteTree(treeModels, StringUtils.isBlank(root));
        }
    }

    /**
     * Tree labels follow the same rule as choice labels: only entities annotated with
     * {@code @EruptI18n} are translated. The language is resolved once per request, so each
     * node costs a single map lookup and labels without a translation fall back to themselves.
     */
    private void translateLabels(EruptModel eruptModel, List<TreeModel> treeModels) {
        if (!eruptModel.isI18n()) return;
        String lang = i18nTranslate.currentLang();
        for (TreeModel treeModel : treeModels) {
            if (null != treeModel.getLabel()) {
                treeModel.setLabel(i18nTranslate.translate(lang, treeModel.getLabel()));
            }
        }
    }

    public Collection<Map<String, Object>> createColumnQuery(EruptModel eruptModel, List<Column> columns, EruptQuery query) {
        List<String> conditionStrings = new ArrayList<>();
        if (null == query.getConditions()) {
            query.setConditions(new ArrayList<>());
        }
        DataProxyInvoke.invoke(eruptModel, (dataProxy -> {
            String condition = dataProxy.beforeFetch(query.getConditions());
            if (StringUtils.isNotBlank(condition)) {
                conditionStrings.add(condition);
            }
        }));
        for (Filter filter : eruptModel.getErupt().filter()) {
            conditionStrings.add(filter.value());
        }
        conditionStrings.addAll(RowPowerInvoke.conditions(eruptModel));
        Optional.ofNullable(query.getConditionStrings()).ifPresent(conditionStrings::addAll);
        conditionStrings.removeIf(Objects::isNull);
        List<Sort> sort = query.getSort();
        if (null == query.getSort() || query.getSort().isEmpty()) {
            sort = Sort.toSortList(eruptModel.getErupt().orderBy());
        }
        Collection<Map<String, Object>> result = DataProcessorManager.getEruptDataProcessor(eruptModel.getClazz())
                .queryColumn(eruptModel, columns, EruptQuery.builder()
                        .conditions(query.getConditions()).conditionStrings(conditionStrings).sort(sort).build());
        DataProxyInvoke.invoke(eruptModel, (dataProxy -> dataProxy.afterFetch(result)));
        return result;
    }

}
