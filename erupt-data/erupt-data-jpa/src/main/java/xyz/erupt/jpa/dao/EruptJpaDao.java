package xyz.erupt.jpa.dao;

import jakarta.annotation.Resource;
import jakarta.persistence.Query;
import jakarta.persistence.metamodel.Attribute;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;
import xyz.erupt.annotation.query.Condition;
import xyz.erupt.annotation.sub_field.View;
import xyz.erupt.core.constant.EruptConst;
import xyz.erupt.core.query.Aggregate;
import xyz.erupt.core.query.EruptQuery;
import xyz.erupt.core.util.EruptUtil;
import xyz.erupt.core.view.EruptFieldModel;
import xyz.erupt.core.view.EruptModel;
import xyz.erupt.core.view.Page;
import xyz.erupt.jpa.constant.SqlLang;
import xyz.erupt.jpa.service.EntityManagerService;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * @author YuePeng
 * date 2018-10-11.
 */
@Repository
public class EruptJpaDao {

    // prefix of the aliases of queryEruptAggregate, numbered in the order of its aggregates
    private static final String AGGREGATE_ALIAS = "a";

    @Resource
    private EntityManagerService entityManagerService;

    @Transactional
    public void addEntity(Class<?> eruptClass, Object entity) {
        entityManagerService.entityManagerTran(eruptClass, (em) -> em.persist(entity));
    }

    @Transactional
    public void editEntity(Class<?> eruptClass, Object entity) {
        entityManagerService.entityManagerTran(eruptClass, (em) -> em.merge(entity));
    }

    @Transactional
    public void removeEntity(Class<?> eruptClass, Object entity) {
        entityManagerService.entityManagerTran(eruptClass, (em) -> {
            if (em.contains(entity)) {
                em.remove(entity);
            } else {
                em.remove(em.merge(entity));
            }
        });
    }

    public Page queryEruptList(EruptModel eruptModel, Page page, EruptQuery eruptQuery) {
        String hql = EruptJpaUtils.generateEruptJpaHql(eruptModel, EruptJpaUtils.newMap(EruptJpaUtils.getEruptColJpaKeys(eruptModel)), eruptQuery, false);
        String countHql = EruptJpaUtils.generateEruptJpaHql(eruptModel, SqlLang.COUNT_ALL, eruptQuery, true);
        return entityManagerService.getEntityManager(eruptModel.getClazz(), entityManager -> {
            @SuppressWarnings("SqlSourceToSinkFlow")
            Query query = entityManager.createQuery(hql);
            @SuppressWarnings("SqlSourceToSinkFlow")
            Query countQuery = entityManager.createQuery(countHql);
            bindConditions(eruptModel, eruptQuery, query, countQuery);
            page.setTotal((Long) countQuery.getSingleResult());
            if (page.getTotal() > 0) {
                page.setList(query.setMaxResults(page.getPageSize()).setFirstResult((page.getPageIndex() - 1) * page.getPageSize()).getResultList());
            } else {
                page.setList(new ArrayList<>(0));
            }
            return page;
        });
    }

    // The count half of queryEruptList alone: same joins and where clause, no row fetch
    public long countErupt(EruptModel eruptModel, EruptQuery eruptQuery) {
        String countHql = EruptJpaUtils.generateEruptJpaHql(eruptModel, SqlLang.COUNT_ALL, eruptQuery, true);
        return entityManagerService.getEntityManager(eruptModel.getClazz(), entityManager -> {
            @SuppressWarnings("SqlSourceToSinkFlow")
            Query countQuery = entityManager.createQuery(countHql);
            bindConditions(eruptModel, eruptQuery, countQuery);
            return (Long) countQuery.getSingleResult();
        });
    }

    /**
     * Column totals over every row the query matches, in one SQL round trip:
     * {@code select new map(sum(E.amount) as a0, count(distinct E.owner) as a1, ...)} with the
     * same joins and where clause as the list query.
     */
    public Map<String, Object> queryEruptAggregate(EruptModel eruptModel, EruptQuery eruptQuery, List<Aggregate> aggregates) {
        return entityManagerService.getEntityManager(eruptModel.getClazz(), entityManager -> {
            // a @Transient field (filled by a DataProxy) has no column: leave it out and the
            // service computes it over the fetched rows instead
            Set<String> persistent = entityManager.getMetamodel().entity(eruptModel.getClazz()).getAttributes()
                    .stream().map(Attribute::getName).collect(Collectors.toSet());
            List<Aggregate> mapped = aggregates.stream()
                    .filter(a -> persistent.contains(a.getPath().split("\\" + EruptConst.DOT)[0])).collect(Collectors.toList());
            Map<String, Object> result = new LinkedHashMap<>();
            if (mapped.isEmpty()) return result;
            List<String> cols = new ArrayList<>();
            for (int i = 0; i < mapped.size(); i++) {
                Aggregate aggregate = mapped.get(i);
                String path = EruptJpaUtils.completeHqlPath(eruptModel.getEruptName(), EruptJpaUtils.legalPath(aggregate.getPath()));
                cols.add(aggregateHql(aggregate.getStatistic(), path) + EruptJpaUtils.AS + AGGREGATE_ALIAS + i);
            }
            String hql = EruptJpaUtils.generateEruptJpaHql(eruptModel, EruptJpaUtils.newMap(cols), eruptQuery, true);
            @SuppressWarnings("SqlSourceToSinkFlow")
            Query query = entityManager.createQuery(hql);
            bindConditions(eruptModel, eruptQuery, query);
            @SuppressWarnings("unchecked")
            Map<String, Object> row = (Map<String, Object>) query.getSingleResult();
            for (int i = 0; i < mapped.size(); i++) {
                result.put(mapped.get(i).getKey(), row.get(AGGREGATE_ALIAS + i));
            }
            return result;
        });
    }

    private static String aggregateHql(View.Statistic statistic, String path) {
        return switch (statistic) {
            case COUNT -> SqlLang.call(SqlLang.COUNT, path);
            case DISTINCT_COUNT -> SqlLang.call(SqlLang.COUNT, SqlLang.DISTINCT + path);
            case SUM -> SqlLang.call(SqlLang.SUM, path);
            case AVG -> SqlLang.call(SqlLang.AVG, path);
            case MAX -> SqlLang.call(SqlLang.MAX, path);
            case MIN -> SqlLang.call(SqlLang.MIN, path);
            default -> throw new IllegalArgumentException("no aggregate for " + statistic);
        };
    }

    /**
     * Binds the typed search conditions of a query onto every JPA query built from the same
     * hql; the parameter names are the condition keys with dots replaced, as the hql
     * generator writes them.
     */
    private static void bindConditions(EruptModel eruptModel, EruptQuery eruptQuery, Query... queries) {
        if (null == eruptQuery.getConditions()) return;
        Map<String, EruptFieldModel> eruptFieldMap = eruptModel.getEruptFieldMap();
        for (Condition condition : eruptQuery.getConditions()) {
            EruptFieldModel eruptFieldModel = eruptFieldMap.get(condition.getKey());
            condition.setKey(condition.getKey().replace(EruptConst.DOT, "_"));
            for (Query query : queries) {
                switch (condition.getExpression()) {
                    case EQ:
                    case NEQ:
                    case GT:
                    case GTE:
                    case LT:
                    case LTE:
                        query.setParameter(condition.getKey(), EruptUtil.convertObjectType(eruptFieldModel, condition.getValue()));
                        break;
                    case LIKE:
                    case NOT_LIKE:
                        query.setParameter(condition.getKey(), EruptJpaUtils.PERCENT + condition.getValue() + EruptJpaUtils.PERCENT);
                        break;
                    case RANGE:
                        List<?> list = (List<?>) condition.getValue();
                        query.setParameter(EruptJpaUtils.L_VAL_KEY + condition.getKey(), EruptUtil.convertObjectType(eruptFieldModel, list.get(0)));
                        query.setParameter(EruptJpaUtils.R_VAL_KEY + condition.getKey(), EruptUtil.convertObjectType(eruptFieldModel, list.get(1)));
                        break;
                    case IN:
                    case NOT_IN:
                        List<Object> listIn = new ArrayList<>();
                        for (Object o : (List<?>) condition.getValue()) {
                            listIn.add(EruptUtil.convertObjectType(eruptFieldModel, o));
                        }
                        query.setParameter(condition.getKey(), listIn);
                        break;
                    case NULL:
                    case NOT_NULL:
                        break;
                }
            }
        }
    }

}
