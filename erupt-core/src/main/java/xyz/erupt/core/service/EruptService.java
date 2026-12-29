package xyz.erupt.core.service;

import xyz.erupt.core.scope.EruptScopeService;
import jakarta.annotation.Resource;
import jakarta.servlet.http.HttpServletRequest;
import lombok.SneakyThrows;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.springframework.stereotype.Service;
import xyz.erupt.annotation.EruptField;
import xyz.erupt.annotation.Vis;
import xyz.erupt.annotation.sub_field.EditType;
import xyz.erupt.core.util.ReflectUtil;
import xyz.erupt.annotation.sub_field.View;
import xyz.erupt.annotation.sub_field.ViewType;
import xyz.erupt.annotation.config.QueryExpression;
import xyz.erupt.annotation.fun.FieldPowerHandler;
import xyz.erupt.annotation.fun.PowerObject;
import xyz.erupt.annotation.query.Condition;
import xyz.erupt.annotation.sub_erupt.*;
import xyz.erupt.core.constant.EruptConst;
import xyz.erupt.core.constant.EruptReqHeader;
import xyz.erupt.core.exception.EruptApiErrorTip;
import xyz.erupt.core.exception.EruptNoLegalPowerException;
import xyz.erupt.core.exception.EruptWebApiRuntimeException;
import xyz.erupt.core.i18n.I18nTranslate;
import xyz.erupt.core.invoke.DataProcessorManager;
import xyz.erupt.core.invoke.DataProxyInvoke;
import xyz.erupt.core.invoke.RowPowerInvoke;
import xyz.erupt.core.invoke.EruptRemoteRouterManager;
import xyz.erupt.core.invoke.FieldPowerInvoke;
import xyz.erupt.core.query.Aggregate;
import xyz.erupt.core.query.EruptQuery;
import xyz.erupt.core.util.*;
import xyz.erupt.core.view.EruptFieldModel;
import xyz.erupt.core.view.EruptModel;
import xyz.erupt.core.view.Page;
import xyz.erupt.core.view.TableQuery;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.BiConsumer;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * @author YuePeng
 * date 2020-02-29
 */
@Service
@Slf4j
public class EruptService {

    @Resource
    private HttpServletRequest request;

    @Resource
    private EruptScopeService eruptScopeService;

    /**
     * @param eruptModel      eruptModel
     * @param tableQuery      Front-end query object
     * @param serverCondition Custom conditions
     * @param customCondition Condition string
     */
    public Page getEruptData(EruptModel eruptModel, TableQuery tableQuery, List<Condition> serverCondition, String... customCondition) {
        // erupt-cloud: forward the list query to the owning node, which runs its own filters/permissions
        if (eruptModel.isRemote()) {
            return EruptRemoteRouterManager.get().tableQuery(eruptModel.getEruptName(), tableQuery);
        }
        Erupts.powerLegal(eruptModel, PowerObject::isQuery);
        EruptQuery eruptQuery = this.assembleQuery(eruptModel, tableQuery, serverCondition, customCondition);
        // a dependent link tree without a selected node has nothing to list
        if (null == eruptQuery) return new Page();
        Page page = DataProcessorManager.getEruptDataProcessor(eruptModel.getClazz()).queryList(eruptModel, tableQuery, eruptQuery);
        DataProxyInvoke.invoke(eruptModel, (dataProxy -> dataProxy.afterFetch(page.getList())));
        Optional.ofNullable(page.getList()).ifPresent(it -> this.dropHidden(eruptModel, it));
        Optional.ofNullable(page.getList()).ifPresent(it -> DataHandlerUtil.convertDataToEruptView(eruptModel, it));
        DataProxyInvoke.invoke(eruptModel, (dataProxy -> Optional.ofNullable(dataProxy.alert(eruptQuery.getConditions())).ifPresent(page::setAlert)));
        DataProxyInvoke.invoke(eruptModel, (dataProxy -> Optional.ofNullable(dataProxy.extraContent(eruptQuery.getConditions(), page.getList())).ifPresent(page::setExtraContent)));
        return page;
    }


    // sub tables a list has no column for: it shows a mark per row that opens the record on them
    private static final List<EditType> SUB_TABLE_TYPES = Arrays.asList(EditType.TAB_TABLE_ADD, EditType.TAB_TABLE_REFER, EditType.TAB_TREE, EditType.MULTI_FORM);

    /**
     * A list does not read the to-many fields of its rows: their column only shows a mark that
     * opens them, and a sub table with no column gets one too. Each row gets a flag under the
     * column's key, whether it holds anything there, so the mark is drawn only where there is
     * something to open; a source that cannot tell leaves the flag out.
     */
    public void markSubTables(EruptModel eruptModel, Collection<Map<String, Object>> rows) {
        if (null == rows || rows.isEmpty() || eruptModel.isRemote()) return;
        String pk = eruptModel.getErupt().primaryKeyCol();
        List<Object> ids = rows.stream().map(row -> row.get(pk)).filter(Objects::nonNull).collect(Collectors.toList());
        if (ids.isEmpty()) return;
        IEruptDataService dataService = DataProcessorManager.getEruptDataProcessor(eruptModel.getClazz());
        for (EruptFieldModel fieldModel : eruptModel.getEruptFieldModels()) {
            if (null == fieldModel.getField() || !Collection.class.isAssignableFrom(fieldModel.getField().getType())) continue;
            EruptField eruptField = fieldModel.getEruptField();
            List<String> keys = new ArrayList<>();
            for (View view : eruptField.views()) {
                // (a view drawing the values themselves has them, or a template of its own)
                if (ViewType.TAB_VIEW != view.type()) continue;
                keys.add(view.column().isEmpty() ? fieldModel.getFieldName()
                        : fieldModel.getFieldName() + "_" + view.column().replace(EruptConst.DOT, "_"));
            }
            // (as the list does: a field with columns of its own shows them, it gets no mark)
            if (keys.isEmpty() && eruptField.views().length == 0 && SUB_TABLE_TYPES.contains(eruptField.edit().type()) && eruptField.edit().show()) {
                keys.add(fieldModel.getFieldName());
            }
            if (keys.isEmpty()) continue;
            Set<String> filled = dataService.filledKeys(eruptModel, fieldModel.getFieldName(), ids);
            if (null == filled) continue;
            for (Map<String, Object> row : rows) {
                boolean has = filled.contains(String.valueOf(row.get(pk)));
                // a source that did read the column keeps what it read
                keys.forEach(key -> row.putIfAbsent(key, has));
            }
        }
    }

    /**
     * Applies the user's field permissions to the rows, for the scene they are read for (a list
     * or an export): a hidden field is taken out, a masked one has its value masked. A JPA query
     * never selects a hidden field, but a source that builds whole rows (a bean, LDAP) or a
     * DataProxy that fills one in afterFetch does. A reference column travels as "field_column",
     * named after the raw views (the proxied ones may be gone).
     */
    private void dropHidden(EruptModel eruptModel, Collection<Map<String, Object>> rows) {
        Map<String, Map<FieldPowerHandler.Scene, FieldPowerHandler.Access>> restrict = FieldPowerInvoke.restrict(eruptModel.getEruptName());
        if (restrict.isEmpty() || rows.isEmpty()) return;
        Set<String> hidden = new HashSet<>(), masked = new HashSet<>();
        restrict.forEach((field, scenes) -> {
            FieldPowerHandler.Access access = scenes.get(FieldPowerInvoke.reading());
            if (FieldPowerHandler.Access.HIDDEN != access && FieldPowerHandler.Access.MASKED != access) return;
            Set<String> keys = FieldPowerHandler.Access.HIDDEN == access ? hidden : masked;
            keys.add(field);
            EruptFieldModel fieldModel = eruptModel.getEruptFieldMap().get(field);
            if (null == fieldModel || null == fieldModel.getField()) return;
            for (View view : fieldModel.getField().getAnnotation(EruptField.class).views()) {
                if (!view.column().isEmpty()) keys.add(field + "_" + view.column().replace(EruptConst.DOT, "_"));
            }
        });
        for (Map<String, Object> row : rows) {
            hidden.forEach(row::remove);
            masked.forEach(key -> row.computeIfPresent(key, (k, value) -> FieldPowerInvoke.mask(value)));
        }
    }

    /**
     * Column totals for the rows a list query matches: every {@code @View(statistic = ...)}
     * column, aggregated by the data source under the same conditions, filters and
     * permissions as the list itself. Empty when the model declares no statistic, the
     * source cannot aggregate, or the model lives on a remote node.
     */
    public Map<String, Object> getEruptAggregate(EruptModel eruptModel, TableQuery tableQuery) {
        if (eruptModel.isRemote()) return Collections.emptyMap();
        Erupts.powerLegal(eruptModel, PowerObject::isQuery);
        List<Aggregate> aggregates = new ArrayList<>();
        for (EruptFieldModel fieldModel : eruptModel.getEruptFieldModels()) {
            for (View view : fieldModel.getEruptField().views()) {
                if (View.Statistic.NONE == view.statistic()) continue;
                String field = fieldModel.getFieldName();
                // a reference view names a property of the referenced entity; its row key joins the two with "_"
                String path = view.column().isEmpty() ? field : field + EruptConst.DOT + view.column();
                String key = view.column().isEmpty() ? field : field + "_" + view.column().replace(EruptConst.DOT, "_");
                aggregates.add(new Aggregate(path, key, view.statistic()));
            }
        }
        if (aggregates.isEmpty()) return Collections.emptyMap();
        EruptQuery eruptQuery = this.assembleQuery(eruptModel, tableQuery, null);
        if (null == eruptQuery) return Collections.emptyMap();
        Map<String, Object> result = new LinkedHashMap<>();
        Optional.ofNullable(DataProcessorManager.getEruptDataProcessor(eruptModel.getClazz()).aggregate(eruptModel, eruptQuery, aggregates))
                .ifPresent(result::putAll);
        // columns the source could not aggregate (transient fields a DataProxy fills in afterFetch)
        // are computed over the result as the list endpoint would deliver it. That is a full
        // fetch, so it is bounded: beyond the cap the total is reported as unknown (null)
        // rather than computed over a partial set, and persistent columns are unaffected.
        List<Aggregate> missing = aggregates.stream().filter(a -> !result.containsKey(a.getKey())).collect(Collectors.toList());
        if (!missing.isEmpty()) {
            TableQuery all = new TableQuery();
            all.setCondition(tableQuery.getCondition());
            all.setLinkTreeVal(tableQuery.getLinkTreeVal());
            all.setVis(tableQuery.getVis());
            all.setPageIndex(1);
            all.setPageSize(AGGREGATE_FALLBACK_ROWS);
            Page page = this.getEruptData(eruptModel, all, null);
            boolean complete = null != page.getTotal() && page.getTotal() <= AGGREGATE_FALLBACK_ROWS;
            List<Map<String, Object>> list = new ArrayList<>(Optional.ofNullable(page.getList()).orElse(Collections.emptyList()));
            for (Aggregate aggregate : missing) {
                result.put(aggregate.getKey(), complete ? AggregateUtil.compute(list, aggregate) : null);
            }
        }
        return result;
    }

    // rows an in-memory statistic may scan; a computed column on a bigger result shows no total
    private static final int AGGREGATE_FALLBACK_ROWS = 2000;

    /**
     * The conditions, filters and sort a list request resolves to, shared by the list and
     * aggregate queries; null when a dependent link tree has no selected node.
     */
    private EruptQuery assembleQuery(EruptModel eruptModel, TableQuery tableQuery, List<Condition> serverCondition, String... customCondition) {
        List<Condition> legalConditions = EruptUtil.geneEruptSearchCondition(eruptModel, tableQuery.getCondition());
        List<String> conditionStrings = new ArrayList<>();
        // like a condition the model does not offer, a sort it does not offer is dropped: a name that is no field would
        // fail in the query and answer with its text, and one that is no sortable column would order rows by a value not shown
        if (null != tableQuery.getSort()) {
            tableQuery.setSort(tableQuery.getSort().stream().filter(sort -> null != sort && EruptUtil.sortable(eruptModel, sort.getField()))
                    .collect(Collectors.toCollection(ArrayList::new)));
        }
        //DependTree logic
        LinkTree dependTree = eruptModel.getErupt().linkTree();
        if (StringUtils.isNotBlank(dependTree.field())) {
            if (null == tableQuery.getLinkTreeVal()) {
                if (dependTree.dependNode()) return null;
            } else {
                EruptModel treeErupt = EruptCoreService.getErupt(ReflectUtil.findClassField(eruptModel.getClazz(), dependTree.field()).getType().getSimpleName());
                EruptFieldModel pk = treeErupt.getEruptFieldMap().get(treeErupt.getErupt().primaryKeyCol());
                conditionStrings.add(String.format("%s in (%s)", dependTree.field() + EruptConst.DOT + pk.getFieldName(),
                        TypeUtil.arrayToConditonString(tableQuery.getLinkTreeVal(), pk.getField().getType())));
            }
        }
        Layout layout = eruptModel.getErupt().layout();
        if (Layout.PagingType.FRONT == layout.pagingType()) {
            tableQuery.setPageSize(layout.pageSizes()[layout.pageSizes().length - 1]);
        } else if (Layout.PagingType.NONE == layout.pagingType()) {
            // one page stands for the whole list, ten times the largest page size as Layout.PagingType says
            tableQuery.setPageSize(layout.pageSizes()[layout.pageSizes().length - 1] * 10);
        }
        this.drillProcess(eruptModel, (link, val) -> {
            conditionStrings.add(String.format(val instanceof String ? "%s = '%s'" : "%s = %s", link.linkErupt().getSimpleName() + EruptConst.DOT + link.joinColumn(), val));
            if (StringUtils.isNotBlank(link.linkCondition())) conditionStrings.add(link.linkCondition());
        });
        conditionStrings.addAll(Arrays.asList(customCondition));
        conditionStrings.addAll(RowPowerInvoke.conditions(eruptModel));
        DataProxyInvoke.invoke(eruptModel, (dataProxy -> Optional.ofNullable(dataProxy.beforeFetch(legalConditions)).ifPresent(conditionStrings::add)));
        if (null != tableQuery.getVis()) {
            for (Vis vis : eruptModel.getErupt().vis()) {
                if (vis.code().equals(tableQuery.getVis())) {
                    for (Filter filter : vis.filter()) {
                        conditionStrings.add(filter.value());
                    }
                    if (vis.orderBy().length > 0) {
                        if (null == tableQuery.getSort() || tableQuery.getSort().isEmpty()) {
                            tableQuery.setSort(new ArrayList<>());
                            for (Sort sort : vis.orderBy()) {
                                tableQuery.getSort().add(new xyz.erupt.annotation.query.Sort(sort.field(), sort.direction()));
                            }
                        }
                    }
                }
            }
        }
        DragSort dragSort = eruptModel.getErupt().dragSort();
        if (StringUtils.isNotBlank(dragSort.field()) && (null == tableQuery.getSort() || tableQuery.getSort().isEmpty())) {
            tableQuery.setSort(new ArrayList<>());
            tableQuery.getSort().add(new xyz.erupt.annotation.query.Sort(dragSort.field(), xyz.erupt.annotation.query.Direction.ASC));
        }
        Optional.ofNullable(serverCondition).ifPresent(legalConditions::addAll);
        legalConditions.addAll(eruptScopeService.conditions(eruptModel));
        return EruptQuery.builder().sort(tableQuery.getSort()).conditionStrings(conditionStrings).conditions(legalConditions).build();
    }

    @SneakyThrows
    public void drillProcess(EruptModel eruptModel, BiConsumer<Link, Object> consumer) {
        // Drill headers only exist on MVC threads; skip when called from non-request
        // contexts such as AI tool execution (langchain4j worker threads)
        if (!EruptSpringUtil.isMvcContext()) return;
        String drill = request.getHeader(EruptReqHeader.DRILL);
        if (null != drill) {
            String drillValue = request.getHeader(EruptReqHeader.DRILL_VALUE);
            String sourceErupt = request.getHeader(EruptReqHeader.DRILL_SOURCE_ERUPT);
            if (null == drillValue || null == sourceErupt) {
                throw new EruptWebApiRuntimeException("Drill Header Illegal ，Lack：" + EruptReqHeader.DRILL_VALUE + "," + EruptReqHeader.DRILL_SOURCE_ERUPT);
            }
            EruptModel sourceModel = EruptCoreService.getErupt(sourceErupt);
            Link link = Stream.of(sourceModel.getErupt().drills()).filter(it -> drill.equals(it.code()))
                    .findFirst().orElseThrow(EruptNoLegalPowerException::new).link();
            if (!link.linkErupt().getSimpleName().equals(eruptModel.getEruptName())) {
                throw new EruptWebApiRuntimeException("Illegal erupt from " + drill);
            }
            Object data = DataProcessorManager.getEruptDataProcessor(sourceModel.getClazz()).findDataById(sourceModel, EruptUtil.toEruptId(sourceModel, drillValue));
            Field field = ReflectUtil.findClassField(sourceModel.getClazz(), link.column());
            field.setAccessible(true);
            Object val = field.get(data);
            consumer.accept(link, val);
        }
    }

    // Oracle caps an in-list at 1000 entries
    private static final int VERIFY_ID_CHUNK = 500;

    /**
     * Verify the usage permissions of the ID
     *
     * @param eruptModel eruptModel
     * @param id         PK
     */
    public void verifyIdPermissions(EruptModel eruptModel, String id) {
        this.verifyIdPermissions(eruptModel, Collections.singletonList(id));
    }

    /**
     * A row just written has to be one the user's row permissions reach: one may neither add a
     * row beyond one's own reach nor move one out of it. Called inside the write's transaction,
     * which the refusal rolls back.
     */
    public void verifyRowWritten(EruptModel eruptModel, Object pk) {
        List<String> rowPower = RowPowerInvoke.conditions(eruptModel);
        if (rowPower.isEmpty()) return;
        List<Condition> conditions = List.of(new Condition(eruptModel.getErupt().primaryKeyCol(), pk, QueryExpression.EQ));
        if (DataProcessorManager.getEruptDataProcessor(eruptModel.getClazz()).count(eruptModel,
                EruptQuery.builder().conditions(conditions).conditionStrings(rowPower).build()) < 1) {
            throw new EruptApiErrorTip(I18nTranslate.$translate("erupt.row_out_of_reach"));
        }
    }

    /**
     * Same check for a batch of ids in one count query per chunk instead of a page query per id;
     * the joins are all to-one, so count(*) counts rows of the model itself.
     *
     * @param eruptModel eruptModel
     * @param ids        PKs, duplicates allowed
     */
    public void verifyIdPermissions(EruptModel eruptModel, Collection<String> ids) {
        List<String> distinct = new ArrayList<>(new LinkedHashSet<>(ids));
        // A record outside the current scope is treated as missing, whatever id the client sends
        List<Condition> scope = eruptScopeService.conditions(eruptModel);
        // nor may a row the user's row permissions leave out be reached by its id
        List<String> rowPower = RowPowerInvoke.conditions(eruptModel);
        IEruptDataService dataService = DataProcessorManager.getEruptDataProcessor(eruptModel.getClazz());
        for (int i = 0; i < distinct.size(); i += VERIFY_ID_CHUNK) {
            List<String> chunk = distinct.subList(i, Math.min(i + VERIFY_ID_CHUNK, distinct.size()));
            List<Condition> conditions = new ArrayList<>();
            conditions.add(new Condition(eruptModel.getErupt().primaryKeyCol(), new ArrayList<>(chunk), QueryExpression.IN));
            conditions.addAll(scope);
            if (dataService.count(eruptModel, EruptQuery.builder().conditions(conditions).conditionStrings(rowPower).build()) < chunk.size()) {
                throw new EruptNoLegalPowerException();
            }
        }
    }

}
