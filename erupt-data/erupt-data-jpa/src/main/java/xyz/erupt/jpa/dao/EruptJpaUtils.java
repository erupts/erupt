package xyz.erupt.jpa.dao;

import jakarta.persistence.*;
import org.apache.commons.lang3.StringUtils;
import xyz.erupt.annotation.config.QueryExpression;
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

import java.util.Collection;
import java.util.EnumSet;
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

    private static final String PARAM = "p";

    public static final String L_VAL_KEY = "l_";

    public static final String R_VAL_KEY = "r_";

    public static final String PERCENT = "%";

    public static final String AND = SqlLang.AND;

    // Hibernate's hql function reading a column the entity does not map
    private static final String COLUMN = "column";

    // A reference is matched by its id or as a whole: it has no order and no text of its own to compare
    private static final Set<QueryExpression> REFERENCE_EXPRESSIONS = EnumSet.of(QueryExpression.EQ, QueryExpression.NEQ,
            QueryExpression.IN, QueryExpression.NOT_IN, QueryExpression.NULL, QueryExpression.NOT_NULL);

    public static final String AS = SqlLang.AS;

    public static final String LEFT_JOIN = SqlLang.LEFT_JOIN;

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
        return SqlLang.call(COLUMN, eruptModel.getEruptName() + SqlLang.DOT + legalPath(field.getFieldName())
                + AS + field.getField().getType().getSimpleName());
    }

    // hql's row as a map keyed by the column aliases
    public static String newMap(Collection<String> columns) {
        return SqlLang.call(SqlLang.NEW_MAP, String.join(SqlLang.COMMA, columns));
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
            hql.append(SqlLang.SELECT).append(cols).append(SqlLang.FROM)
                    .append(eruptModel.getEruptName()).append(AS).append(eruptModel.getEruptName());
            // Fix the defect where the query result is incorrect when configuring multi-level display for the view
            // If the view is configured for multi-level display, a manual left join association must be performed; otherwise, the query result will be incomplete due to the cross join automatically generated by JPA.
            // Here, call the rewritten generateEruptJoinHql method
            hql.append(generateEruptJoinHql(eruptModel));

        } else {
            hql.append(SqlLang.FROM).append(eruptModel.getEruptName());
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
        StringBuilder hql = new StringBuilder(SqlLang.WHERE).append(SqlLang.ALWAYS_TRUE);
        // condition
        if (null != conditions) {
            for (int i = 0; i < conditions.size(); i++) {
                Condition condition = conditions.get(i);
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

                    QueryExpression expression = condition.getExpression();
                    if (isReference && !REFERENCE_EXPRESSIONS.contains(expression)) continue;
                    boolean whole = isReference && (expression == QueryExpression.NULL || expression == QueryExpression.NOT_NULL);
                    String predicate = predicate(expression, whole ? condition.getKey() : _key, param(i));
                    if (null != predicate) hql.append(AND).append(predicate);
                } else {
                    hql.append(AND).append(predicate(QueryExpression.EQ, legalPath(condition.getKey()), param(i)));
                }
            }
        }
        for (Filter filter : eruptModel.getErupt().filter()) {
            if (StringUtils.isNotBlank(filter.value())) hql.append(AND).append(filter.value());
        }
        Optional.ofNullable(customCondition).ifPresent(it -> it.forEach(str -> {
            if (StringUtils.isNotBlank(str)) hql.append(EruptJpaUtils.AND).append(str);
        }));
        return hql.toString();
    }

    // The parameter the value of a condition is bound under: its place in the list, since a search,
    // a depend and a scope may each put a condition on the same field
    public static String param(int index) {
        return PARAM + index;
    }

    // The hql of one condition on a path, its value bound under the parameter name; null for an expression that restricts nothing
    private static String predicate(QueryExpression expression, String path, String param) {
        String value = SqlLang.NAMED_PARAM + param;
        return switch (expression) {
            case EQ -> path + SqlLang.EQ + value;
            case NEQ -> path + SqlLang.NE + value;
            case GT -> path + SqlLang.GT + value;
            case GTE -> path + SqlLang.GE + value;
            case LT -> path + SqlLang.LT + value;
            case LTE -> path + SqlLang.LE + value;
            case LIKE -> path + SqlLang.LIKE + value;
            case NOT_LIKE -> path + SqlLang.NOT_LIKE + value;
            case RANGE -> path + SqlLang.BETWEEN + SqlLang.NAMED_PARAM + L_VAL_KEY + param + SqlLang.AND + SqlLang.NAMED_PARAM + R_VAL_KEY + param;
            // the path of a reference is its id (field.id), so in works for references too
            case IN -> path + SqlLang.IN + SqlLang.LEFT_BRACKET + value + SqlLang.RIGHT_BRACKET;
            case NOT_IN -> path + SqlLang.NOT_IN + SqlLang.LEFT_BRACKET + value + SqlLang.RIGHT_BRACKET;
            case NULL -> path + SqlLang.IS_NULL;
            case NOT_NULL -> path + SqlLang.IS_NOT_NULL;
            case AUTO -> null;
        };
    }

    // The table sorts a column of a reference by the alias it is selected as, "field_column", which is no path of the entity
    private static String sortPath(EruptModel eruptModel, String sortField) {
        if (null == sortField || eruptModel.getEruptFieldMap().containsKey(sortField)) return sortField;
        for (EruptFieldModel field : eruptModel.getEruptFieldModels()) {
            for (View view : field.getEruptField().views()) {
                if (!view.column().isEmpty() && sortField.equals(field.getFieldName() + "_" + view.column().replace(EruptConst.DOT, "_"))) {
                    return field.getFieldName() + EruptConst.DOT + view.column();
                }
            }
        }
        return sortField;
    }

    public static String geneEruptHqlOrderBy(EruptModel eruptModel, List<Sort> sorts) {
        // a field hidden from the rows being read, or masked in them, would still give its values away through their order
        if (null != sorts) sorts = sorts.stream().map(sort -> new Sort(sortPath(eruptModel, sort.getField()), sort.getDirection())).filter(sort -> !FieldPowerInvoke.veiled(eruptModel.getEruptName(),
                StringUtils.substringBefore(sort.getField(), EruptConst.DOT), FieldPowerInvoke.reading())).toList();
        if (sorts != null && !sorts.isEmpty()) {
            String hql = sorts.stream()
                    .map(sort -> EruptJpaUtils.fieldPath(eruptModel, legalPath(sort.getField())) + SqlLang.SPACE + sort.getDirection().name())
                    .collect(Collectors.joining(SqlLang.COMMA));
            return SqlLang.ORDER_BY + hql;
        } else if (StringUtils.isNotBlank(eruptModel.getErupt().orderBy())) {
            return SqlLang.ORDER_BY + EruptJpaUtils.completeHqlPath(eruptModel.getEruptName(), eruptModel.getErupt().orderBy());
        } else {
            return StringUtils.EMPTY;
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
