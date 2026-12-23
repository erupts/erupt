package xyz.erupt.jpa.service;

import jakarta.annotation.Resource;
import jakarta.persistence.FlushModeType;
import jakarta.persistence.ManyToMany;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.OneToMany;
import jakarta.persistence.OneToOne;
import jakarta.persistence.PersistenceUnitUtil;
import jakarta.persistence.Query;
import jakarta.persistence.criteria.CriteriaQuery;
import jakarta.persistence.criteria.Root;
import jakarta.persistence.metamodel.PluralAttribute;
import lombok.SneakyThrows;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.hibernate.Hibernate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import xyz.erupt.annotation.query.Condition;
import xyz.erupt.annotation.sub_erupt.Filter;
import xyz.erupt.core.extend.ExtendColumn;
import xyz.erupt.core.extend.ExtendColumnType;
import xyz.erupt.core.extend.ExtendDataService;
import xyz.erupt.core.extend.ExtendStore;
import xyz.erupt.core.annotation.EruptDataSource;
import xyz.erupt.core.constant.EruptConst;
import xyz.erupt.core.invoke.DataProcessorManager;
import xyz.erupt.core.query.Aggregate;
import xyz.erupt.core.query.Column;
import xyz.erupt.core.query.EruptQuery;
import xyz.erupt.core.service.IEruptDataService;
import xyz.erupt.core.util.EruptUtil;
import xyz.erupt.core.util.ReflectUtil;
import xyz.erupt.core.view.EruptFieldModel;
import xyz.erupt.core.view.EruptModel;
import xyz.erupt.core.view.Page;
import xyz.erupt.jpa.constant.SqlLang;
import xyz.erupt.jpa.dao.EruptJpaDao;
import xyz.erupt.jpa.dao.EruptJpaUtils;
import xyz.erupt.jpa.support.JpaSupport;

import java.lang.reflect.Field;
import java.util.*;
import java.util.stream.Collectors;

/**
 * @author YuePeng
 * date 2019-03-06.
 */
@Slf4j
@Service
public class EruptDataServiceDbImpl implements IEruptDataService, ExtendDataService {

    // prefix of the bound parameters of queryColumn, numbered in the order of its conditions
    private static final String PARAM = "p";

    static {
        DataProcessorManager.register(EruptConst.DEFAULT_DATA_PROCESSOR, EruptDataServiceDbImpl.class);
    }

    @Resource
    private EruptExtendColumnService extendColumnService;

    @Resource
    private EruptJpaDao eruptJpaDao;

    @Resource
    private EntityManagerService entityManagerService;

    @Resource
    private JpaSupport jpaSupport;

    // SUPPORTS keeps the EntityManager open for the whole call without starting a transaction,
    // so to-many collections load here and callers can read them without open-in-view
    @Override
    @Transactional(propagation = Propagation.SUPPORTS)
    public Object findDataById(EruptModel eruptModel, Object id) {
        return entityManagerService.getEntityManager(eruptModel.getClazz(), (em) -> {
            Object entity = em.find(eruptModel.getClazz(), id);
            if (null != entity) this.initializeCollections(eruptModel.getClazz(), entity);
            return entity;
        });
    }

    // An IN list is bounded on some databases (Oracle: 1000 values)
    private static final int FIND_ID_CHUNK = 500;

    // One query per chunk of keys instead of one per key, written as a criteria so the dialect owns the SQL
    @Override
    @Transactional(propagation = Propagation.SUPPORTS)
    public List<Object> findDataByIds(EruptModel eruptModel, Collection<?> ids) {
        Class<?> clazz = eruptModel.getClazz();
        List<?> keys = new ArrayList<>(new LinkedHashSet<>(ids));
        return entityManagerService.getEntityManager(clazz, (em) -> {
            PersistenceUnitUtil unit = em.getEntityManagerFactory().getPersistenceUnitUtil();
            Map<Object, Object> found = new HashMap<>();
            for (int i = 0; i < keys.size(); i += FIND_ID_CHUNK) {
                CriteriaQuery<Object> query = em.getCriteriaBuilder().createQuery(Object.class);
                Root<?> root = query.from(clazz);
                query.select(root).where(root.get(eruptModel.getErupt().primaryKeyCol()).in(keys.subList(i, Math.min(i + FIND_ID_CHUNK, keys.size()))));
                for (Object entity : em.createQuery(query).getResultList()) {
                    this.initializeCollections(clazz, entity);
                    found.put(unit.getIdentifier(entity), entity);
                }
            }
            // in the order asked for, as the read of one key after the other answers them
            return ids.stream().map(found::get).filter(Objects::nonNull).collect(Collectors.toList());
        });
    }

    private void initializeCollections(Class<?> clazz, Object entity) {
        ReflectUtil.findClassAllFields(clazz, field -> {
            if (null != field.getAnnotation(OneToMany.class) || null != field.getAnnotation(ManyToMany.class)) {
                try {
                    field.setAccessible(true);
                    Hibernate.initialize(field.get(entity));
                } catch (IllegalAccessException e) {
                    throw new RuntimeException(e);
                }
            }
        });
    }


    // One query per chunk of keys: the rows that join to at least one element of the field
    @Override
    @Transactional(propagation = Propagation.SUPPORTS)
    public Set<String> filledKeys(EruptModel eruptModel, String field, Collection<?> ids) {
        Class<?> clazz = eruptModel.getClazz();
        String pk = eruptModel.getErupt().primaryKeyCol();
        List<?> keys = new ArrayList<>(new LinkedHashSet<>(ids));
        return entityManagerService.getEntityManager(clazz, (em) -> {
            // a collection stored in a column of its own (a JSON Set) is read with the row: nothing to join, the list has it
            if (!(em.getMetamodel().entity(clazz).getAttribute(field) instanceof PluralAttribute)) return null;
            Set<String> filled = new HashSet<>();
            for (int i = 0; i < keys.size(); i += FIND_ID_CHUNK) {
                CriteriaQuery<Object> query = em.getCriteriaBuilder().createQuery(Object.class);
                Root<?> root = query.from(clazz);
                root.join(field);
                query.select(root.get(pk)).distinct(true).where(root.get(pk).in(keys.subList(i, Math.min(i + FIND_ID_CHUNK, keys.size()))));
                em.createQuery(query).getResultList().forEach(key -> filled.add(String.valueOf(key)));
            }
            return filled;
        });
    }

    @Override
    public Page queryList(EruptModel eruptModel, Page page, EruptQuery query) {
        return eruptJpaDao.queryEruptList(eruptModel, page, query);
    }

    @Override
    public long count(EruptModel eruptModel, EruptQuery query) {
        return eruptJpaDao.countErupt(eruptModel, query);
    }

    @Override
    public Map<String, Object> aggregate(EruptModel eruptModel, EruptQuery eruptQuery, List<Aggregate> aggregates) {
        return eruptJpaDao.queryEruptAggregate(eruptModel, eruptQuery, aggregates);
    }

    @Override
    @SneakyThrows
    public void addData(EruptModel eruptModel, Object data) {
        this.loadSupport(data);
        eruptJpaDao.addEntity(eruptModel.getClazz(), data);
    }

    @Override
    public void editData(EruptModel eruptModel, Object data) {
        this.loadSupport(data);
        eruptJpaDao.editEntity(eruptModel.getClazz(), data);
    }

    @Override
    public void editScope(EruptModel eruptModel, Runnable edit) {
        // a model on its own data source is loaded through a session that is closed by now: nothing to hold back
        if (null != eruptModel.getClazz().getAnnotation(EruptDataSource.class)) {
            edit.run();
            return;
        }
        entityManagerService.getEntityManager(eruptModel.getClazz(), (em) -> {
            FlushModeType flushMode = em.getFlushMode();
            em.setFlushMode(FlushModeType.COMMIT);
            try {
                edit.run();
                // write the edit now, so afterUpdate and the rest of the transaction query the saved row
                em.flush();
            } finally {
                em.setFlushMode(flushMode);
            }
            return null;
        });
    }

    @Override
    public void batchAddData(EruptModel eruptModel, List<?> objectList) {
        for (Object data : objectList) {
            this.loadSupport(data);
        }
        entityManagerService.entityManagerTran(eruptModel.getClazz(), (em) -> {
            for (int i = 0; i < objectList.size(); i++) {
                Object entity = objectList.get(i);
                em.persist(entity);
                if (i % 500 == 0) em.flush();
            }
        });
    }

    private void loadSupport(Object jpaEntity) {
        for (Field field : jpaEntity.getClass().getDeclaredFields()) {
            jpaSupport.referencedColumnNameSupport(jpaEntity, field);
        }
    }

    @Override
    public Map<String, Object> readExtend(EruptModel eruptModel, Object id) {
        return extendColumnService.read(eruptModel, id);
    }

    @Override
    public void writeExtend(EruptModel eruptModel, Object id, Map<String, Object> values) {
        extendColumnService.write(eruptModel, id, values);
    }

    @Override
    public ExtendStore extendStore(EruptModel eruptModel) {
        return extendColumnService.store(eruptModel.getClazz());
    }

    @Override
    public long extendRows(EruptModel eruptModel) {
        return extendColumnService.rows(eruptModel.getClazz());
    }

    @Override
    public List<ExtendColumn> extendColumns(EruptModel eruptModel) {
        return extendColumnService.columns(eruptModel.getClazz());
    }

    @Override
    public void addExtendColumns(EruptModel eruptModel, Map<String, ExtendColumnType> columns) {
        extendColumnService.addColumns(eruptModel.getClazz(), columns);
    }

    @Override
    public void deleteData(EruptModel eruptModel, Object object) {
        eruptJpaDao.removeEntity(eruptModel.getClazz(), object);
    }

    /**
     * Retrieve relevant data based on the list.
     *
     * @param eruptModel eruptModel
     * @param columns    column
     * @param query      query object
     * @return return set
     */
    @Override
    @SuppressWarnings("SqlSourceToSinkFlow")
    public Collection<Map<String, Object>> queryColumn(EruptModel eruptModel, List<Column> columns, EruptQuery query) {
        String name = eruptModel.getEruptName();
        StringBuilder hql = new StringBuilder(SqlLang.SELECT).append(EruptJpaUtils.newMap(columns.stream()
                        .map(it -> EruptJpaUtils.fieldPath(eruptModel, it.getName()) + SqlLang.AS + it.getAlias()).toList()))
                .append(SqlLang.FROM).append(name).append(SqlLang.AS).append(name);
        Set<String> aliasSet = new HashSet<>();
        ReflectUtil.findClassAllFields(eruptModel.getClazz(), field -> {
            if (null != field.getAnnotation(ManyToOne.class) || null != field.getAnnotation(OneToOne.class)) {
                if (!aliasSet.contains(field.getName())) {
                    hql.append(SqlLang.LEFT_JOIN).append(name).append(SqlLang.DOT)
                            .append(field.getName()).append(SqlLang.AS).append(field.getName());
                    aliasSet.add(field.getName());
                }
            }
        });
        hql.append(SqlLang.WHERE).append(SqlLang.ALWAYS_TRUE);
        // client conditions reach the query as bound parameters; only the field path is written
        // into the hql, and it is checked to be an identifier first
        Map<String, Object> params = new LinkedHashMap<>();
        List<Condition> conditions = Optional.ofNullable(query.getConditions()).orElseGet(Collections::emptyList);
        for (Condition condition : conditions) {
            String param = PARAM + params.size();
            EruptFieldModel fieldModel = eruptModel.getEruptFieldMap().get(condition.getKey());
            hql.append(SqlLang.AND).append(null != fieldModel && fieldModel.isExtend()
                            ? EruptJpaUtils.extendColumn(eruptModel, fieldModel) : EruptJpaUtils.legalPath(condition.getKey()))
                    .append(SqlLang.EQ).append(SqlLang.NAMED_PARAM).append(param);
            params.put(param, null == fieldModel ? condition.getValue()
                    : EruptUtil.convertObjectType(fieldModel, condition.getValue()));
        }
        Optional.ofNullable(query.getConditionStrings()).ifPresent(c -> c.forEach(it -> hql.append(SqlLang.AND).append(it)));
        Arrays.stream(eruptModel.getErupt().filter()).map(Filter::value)
                .filter(StringUtils::isNotBlank).forEach(it -> hql.append(SqlLang.AND).append(it));
        if (null != query.getSort() && !query.getSort().isEmpty()) {
            hql.append(SqlLang.ORDER_BY).append(query.getSort().stream()
                    .map(it -> EruptJpaUtils.legalPath(it.getField()) + SqlLang.SPACE + it.getDirection().name().toLowerCase())
                    .collect(Collectors.joining(SqlLang.COMMA)));
        }
        return entityManagerService.getEntityManager(eruptModel.getClazz(), (em) -> {
            Query jpaQuery = em.createQuery(hql.toString());
            params.forEach(jpaQuery::setParameter);
            return jpaQuery.getResultList();
        });
    }

}
