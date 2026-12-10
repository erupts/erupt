package xyz.erupt.jpa.dao;

import jakarta.persistence.*;
import org.apache.commons.lang3.StringUtils;
import xyz.erupt.annotation.query.Condition;
import xyz.erupt.annotation.query.Sort;
import xyz.erupt.annotation.sub_erupt.Filter;
import xyz.erupt.annotation.sub_field.Edit;
import xyz.erupt.annotation.sub_field.EditType;
import xyz.erupt.annotation.sub_field.View;
import xyz.erupt.core.constant.EruptConst;
import xyz.erupt.core.exception.EruptWebApiRuntimeException;
import xyz.erupt.core.invoke.FieldPowerInvoke;
import xyz.erupt.core.query.EruptQuery;
import xyz.erupt.core.util.ReflectUtil;
import xyz.erupt.core.view.EruptFieldModel;
import xyz.erupt.core.view.EruptModel;
import xyz.erupt.jpa.constant.SqlLang;

import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * @author YuePeng date 2018-11-05.
 */
public class EruptJpaUtils {

    public static final String L_VAL_KEY = "l_";

    public static final String R_VAL_KEY = "r_";

    public static final String PERCENT = "%";

    public static final String AND = " and ";

    public static final String AS = " as ";

    public static final String LEFT_JOIN = " left outer join ";

    // A field path names a column and nothing else: dotted java identifiers, no whitespace,
    // quotes, commas or parentheses that would let a client continue the statement.
    private static final Pattern LEGAL_PATH = Pattern.compile("[A-Za-z_$][A-Za-z0-9_$]*(\\.[A-Za-z_$][A-Za-z0-9_$]*)*");

    /**
     * Guard a field path that reaches the hql as an identifier rather than a bound parameter.
     * Sort fields and condition keys arrive from the client, so anything that is not a plain
     * dotted identifier is rejected before it can extend the query.
     */
    public static String legalPath(String path) {
        if (StringUtils.isBlank(path) || !LEGAL_PATH.matcher(path).matches()) {
            throw new EruptWebApiRuntimeException("Illegal query field → " + path);
        }
        return path;
    }

    /**
     * A field added to the model at runtime (erupt-designer extend mode) maps to no attribute: Hibernate's
     * {@code column()} reads its extension column, typed as the field's java type.
     */
    public static String extendColumn(EruptModel eruptModel, EruptFieldModel field) {
        return "column(" + eruptModel.getEruptName() + EruptConst.DOT + legalPath(field.getFieldName())
                + AS + field.getField().getType().getSimpleName() + ")";
    }

    // The hql of a field path on the model, an added field read through its extension column
    public static String fieldPath(EruptModel eruptModel, String path) {
        EruptFieldModel field = eruptModel.getEruptFieldMap().get(path);
        if (null != field && field.isExtend()) return extendColumn(eruptModel, field);
        return completeHqlPath(eruptModel.getEruptName(), path);
    }

    public static Set<String> getEruptColJpaKeys(EruptModel eruptModel) {
        Set<String> cols = new HashSet<>();
        String eruptNameSymbol = eruptModel.getEruptName() + EruptConst.DOT;
        cols.add(eruptNameSymbol + eruptModel.getErupt().primaryKeyCol() + AS + eruptModel.getErupt().primaryKeyCol());
        eruptModel.getEruptFieldModels().forEach(field -> {
            if (field.isExtend()) {
                cols.add(extendColumn(eruptModel, field) + AS + field.getFieldName());
                return;
            }
            if (null != field.getField().getAnnotation(OneToMany.class) || null != field.getField().getAnnotation(ManyToMany.class) || null != field.getField().getAnnotation(ElementCollection.class)) {
                return;
            }
            if (null == field.getField().getAnnotation(OneToOne.class) && field.getEruptField().edit().type() == EditType.COMBINE) {
                return;
            }
            if (null != field.getField().getAnnotation(Transient.class)) {
                return;
            }
            for (View view : field.getEruptField().views()) {
                if (view.column().isEmpty()) {
                    cols.add(eruptNameSymbol + field.getFieldName() + AS + field.getFieldName());
                } else {
                    cols.add(eruptNameSymbol + field.getFieldName() + EruptConst.DOT + view.column() + AS + field.getFieldName() + "_"
                            + view.column().replace(EruptConst.DOT, "_"));
                }
            }
        });
        return cols;
    }

    // Erupt annotation to hql
    public static String generateEruptJpaHql(EruptModel eruptModel, String cols, EruptQuery query, boolean countSql) {
        StringBuilder hql = new StringBuilder();
        if (StringUtils.isNotBlank(cols)) {
            hql.append("select ").append(cols).append(" from ")
                    .append(eruptModel.getEruptName()).append(AS).append(eruptModel.getEruptName());
            // Fix the defect where the query result is incorrect when configuring multi-level display for the view
            // If the view is configured for multi-level display, a manual left join association must be performed; otherwise, the query result will be incomplete due to the cross join automatically generated by JPA.
            // Here, call the rewritten generateEruptJoinHql method
            hql.append(generateEruptJoinHql(eruptModel));

        } else {
            hql.append("from ").append(eruptModel.getEruptName());
        }
        hql.append(geneEruptHqlCondition(eruptModel, query.getConditions(), query.getConditionStrings()));
        if (!countSql) {
            hql.append(geneEruptHqlOrderBy(eruptModel, query.getSort()));
        }
        return hql.toString();
    }

    public static String generateEruptJoinHql(EruptModel eruptModel) {
        StringBuffer hql = new StringBuffer();
        Set<String> pathSet = new HashSet<>();
        Set<String> aliasSet = new HashSet<>();
        ReflectUtil.findClassAllFields(eruptModel.getClazz(), field -> {
            if (null != field.getAnnotation(ManyToOne.class) || null != field.getAnnotation(OneToOne.class)) {
                EruptFieldModel model = eruptModel.getEruptFieldMap().get(field.getName());
                if (model != null) {
                    View[] views = model.getEruptField().views();
                    for (View v : views) {
                        String columnPath = v.column();
                        if (columnPath.contains(EruptConst.DOT)) {
                            String path = eruptModel.getEruptName() + EruptConst.DOT + field.getName() + EruptConst.DOT + columnPath.substring(0, columnPath.lastIndexOf(EruptConst.DOT));
                            if (!pathSet.contains(path)) {
                                hql.append(LEFT_JOIN).append(path);
                                pathSet.add(path);
                            }
                        } else {
                            String alias = field.getName();
                            if (!aliasSet.contains(alias)) {
                                hql.append(LEFT_JOIN).append(eruptModel.getEruptName()).append(EruptConst.DOT).append(field.getName()).append(AS).append(field.getName());
                                aliasSet.add(alias);
                            }
                        }
                    }
                }
            }
        });
        return hql.toString();
    }

    public static String geneEruptHqlCondition(EruptModel eruptModel, List<Condition> conditions, List<String> customCondition) {
        StringBuilder hql = new StringBuilder();
        hql.append(" where 1 = 1 ");
        // condition
        if (null != conditions) {
            for (Condition condition : conditions) {
                EruptFieldModel eruptFieldModel = eruptModel.getEruptFieldMap().get(condition.getKey());
                if (null != eruptFieldModel) {
                    Edit edit = eruptFieldModel.getEruptField().edit();
                    String _key;
                    boolean isReference = false;
                    if (edit.type() == EditType.REFERENCE_TREE) {
                        _key = condition.getKey() + EruptConst.DOT + edit.referenceTreeType().id();
                        isReference = true;
                    } else if (edit.type() == EditType.REFERENCE_TABLE) {
                        _key = condition.getKey() + EruptConst.DOT + edit.referenceTableType().id();
                        isReference = true;
                    } else {
                        _key = EruptJpaUtils.fieldPath(eruptModel, condition.getKey());
                    }

                    switch (condition.getExpression()) {
                        case EQ:
                            hql.append(EruptJpaUtils.AND).append(_key).append("=:").append(condition.getKey());
                            break;
                        case NEQ:
                            hql.append(EruptJpaUtils.AND).append(_key).append("!=:").append(condition.getKey());
                            break;
                        case NULL:
                            hql.append(EruptJpaUtils.AND).append(isReference ? condition.getKey() : _key).append(" is null");
                            break;
                        case NOT_NULL:
                            hql.append(EruptJpaUtils.AND).append(isReference ? condition.getKey() : _key).append(" is not null");
                            break;
                        case GT:
                            if (!isReference) hql.append(EruptJpaUtils.AND).append(_key).append(">:").append(condition.getKey());
                            break;
                        case GTE:
                            if (!isReference) hql.append(EruptJpaUtils.AND).append(_key).append(">=:").append(condition.getKey());
                            break;
                        case LT:
                            if (!isReference) hql.append(EruptJpaUtils.AND).append(_key).append("<:").append(condition.getKey());
                            break;
                        case LTE:
                            if (!isReference) hql.append(EruptJpaUtils.AND).append(_key).append("<=:").append(condition.getKey());
                            break;
                        case LIKE:
                            if (!isReference) hql.append(EruptJpaUtils.AND).append(_key).append(" like :").append(condition.getKey());
                            break;
                        case NOT_LIKE:
                            if (!isReference) hql.append(EruptJpaUtils.AND).append(_key).append(" not like :").append(condition.getKey());
                            break;
                        case RANGE:
                            if (!isReference) hql.append(EruptJpaUtils.AND).append(_key).append(" between :")
                                    .append(L_VAL_KEY).append(condition.getKey()).append(" and :")
                                    .append(R_VAL_KEY).append(condition.getKey());
                            break;
                        case IN:
                            // _key resolves to the reference id path (field.id), so IN works for references too
                            hql.append(EruptJpaUtils.AND).append(_key).append(" in (:").append(condition.getKey()).append(")");
                            break;
                        case NOT_IN:
                            hql.append(EruptJpaUtils.AND).append(_key).append(" not in (:").append(condition.getKey()).append(")");
                            break;
                    }
                } else {
                    hql.append(EruptJpaUtils.AND).append(legalPath(condition.getKey())).append("=:").append(condition.getKey().replace(EruptConst.DOT, "_"));
                }
            }
        }
        for (Filter filter : eruptModel.getErupt().filter()) {
            Optional.ofNullable(filter.value()).ifPresent(it -> hql.append(AND).append(it));
        }
        Optional.ofNullable(customCondition).ifPresent(it -> it.forEach(str -> {
            if (StringUtils.isNotBlank(str)) hql.append(EruptJpaUtils.AND).append(str);
        }));
        return hql.toString();
    }

    public static String geneEruptHqlOrderBy(EruptModel eruptModel, List<Sort> sorts) {
        // a field hidden from the rows being read, or masked in them, would still give its values away through their order
        if (null != sorts) sorts = sorts.stream().filter(sort -> !FieldPowerInvoke.veiled(eruptModel.getEruptName(),
                StringUtils.substringBefore(sort.getField(), EruptConst.DOT), FieldPowerInvoke.reading())).toList();
        if (sorts != null && !sorts.isEmpty()) {
            String hql = sorts.stream()
                    .map(sort -> EruptJpaUtils.fieldPath(eruptModel, legalPath(sort.getField())) + " " + sort.getDirection().name())
                    .collect(Collectors.joining(","));
            return SqlLang.ORDER_BY + hql;
        } else if (StringUtils.isNotBlank(eruptModel.getErupt().orderBy())) {
            return SqlLang.ORDER_BY + EruptJpaUtils.completeHqlPath(eruptModel.getEruptName(), eruptModel.getErupt().orderBy());
        } else {
            return "";
        }
    }

    // In the case of a left join, it is necessary to specify the table information, and this information is generated through this method.
    public static String completeHqlPath(String eruptName, String hqlPath) {
        if (hqlPath.contains(EruptConst.DOT)) {
            return hqlPath;
        } else {
            return eruptName + EruptConst.DOT + hqlPath;
        }
    }

}
