package xyz.erupt.jpa.service;

import jakarta.annotation.Resource;
import jakarta.persistence.EntityManager;
import org.hibernate.Session;
import org.hibernate.engine.spi.SessionFactoryImplementor;
import org.hibernate.persister.entity.AbstractEntityPersister;
import org.springframework.stereotype.Service;
import xyz.erupt.core.constant.EruptConst;
import xyz.erupt.core.view.EruptFieldModel;
import xyz.erupt.core.view.EruptModel;
import xyz.erupt.jpa.dao.EruptJpaUtils;
import xyz.erupt.jpa.extend.ExtendColumnType;

import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.Statement;
import java.util.*;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * Extension columns: the columns added to a model's own table for the fields an administrator added
 * to it at runtime (erupt-designer extend mode). Lists, search and sorting read them in the list hql
 * ({@link EruptJpaUtils#extendColumn}); this service reads and writes them for one record and adds them.
 * <p>
 * Every statement is built from the model's mapping and from column names checked to be plain
 * identifiers; values are always bound, never written into the sql.
 *
 * @author YuePeng
 * date 2026-12-09
 */
@Service
public class EruptExtendColumnService {

    private static final Pattern COLUMN = Pattern.compile("[A-Za-z][A-Za-z0-9_]{0,62}");

    @Resource
    private EntityManagerService entityManagerService;

    // The values of the record's added fields, keyed by field name
    @SuppressWarnings({"unchecked", "SqlSourceToSinkFlow"})
    public Map<String, Object> read(EruptModel eruptModel, Object id) {
        List<EruptFieldModel> fields = eruptModel.getEruptFieldModels().stream().filter(EruptFieldModel::isExtend).toList();
        if (fields.isEmpty()) return Map.of();
        String name = eruptModel.getEruptName();
        String hql = "select new map(" + fields.stream().map(it -> EruptJpaUtils.extendColumn(eruptModel, it) + EruptJpaUtils.AS + it.getFieldName())
                .collect(Collectors.joining(", ")) + ") from " + name + EruptJpaUtils.AS + name
                + " where " + name + EruptConst.DOT + EruptJpaUtils.legalPath(eruptModel.getErupt().primaryKeyCol()) + " = :id";
        return entityManagerService.getEntityManager(eruptModel.getClazz(), em -> {
            List<Map<String, Object>> rows = em.createQuery(hql).setParameter("id", id).getResultList();
            return rows.isEmpty() ? Map.of() : new LinkedHashMap<>(rows.get(0));
        });
    }

    // Write values of the record's added fields; the record exists, or is pending in the current transaction
    public void write(EruptModel eruptModel, Object id, Map<String, Object> values) {
        List<EruptFieldModel> fields = values.keySet().stream().map(eruptModel.getEruptFieldMap()::get)
                .filter(it -> null != it && it.isExtend()).toList();
        if (fields.isEmpty()) return;
        entityManagerService.entityManagerTran(eruptModel.getClazz(), em -> {
            // the insert or update of the entity itself goes first, so the row is there to update
            em.flush();
            AbstractEntityPersister persister = persister(em, eruptModel.getClazz());
            String sql = "update " + persister.getTableName() + " set "
                    + fields.stream().map(it -> column(it.getFieldName()) + " = ?").collect(Collectors.joining(", "))
                    + " where " + persister.getIdentifierColumnNames()[0] + " = ?";
            em.unwrap(Session.class).doWork(connection -> {
                try (PreparedStatement statement = connection.prepareStatement(sql)) {
                    int index = 1;
                    for (EruptFieldModel field : fields) {
                        Object value = values.get(field.getFieldName());
                        if (null == value) {
                            statement.setNull(index++, ExtendColumnType.of(field.getField().getType()).getSqlType());
                        } else {
                            statement.setObject(index++, value);
                        }
                    }
                    statement.setObject(index, id);
                    statement.executeUpdate();
                }
            });
        });
    }

    // The columns the model's table has, lower case
    public Set<String> columns(Class<?> eruptClass) {
        Set<String> columns = new HashSet<>();
        entityManagerService.entityManagerTran(eruptClass, em -> {
            String sql = "select * from " + persister(em, eruptClass).getTableName() + " where 1 = 0";
            em.unwrap(Session.class).doWork(connection -> {
                try (Statement statement = connection.createStatement(); ResultSet rs = statement.executeQuery(sql)) {
                    ResultSetMetaData meta = rs.getMetaData();
                    for (int i = 1; i <= meta.getColumnCount(); i++) columns.add(meta.getColumnName(i).toLowerCase());
                }
            });
        });
        return columns;
    }

    // Add the columns the table does not have yet; one that exists is left as it is, so adding is safe to repeat
    @SuppressWarnings("SqlSourceToSinkFlow")
    public void addColumns(Class<?> eruptClass, Map<String, ExtendColumnType> columns) {
        Set<String> existing = this.columns(eruptClass);
        Map<String, ExtendColumnType> missing = new LinkedHashMap<>();
        columns.forEach((name, type) -> {
            if (!existing.contains(column(name).toLowerCase())) missing.put(name, type);
        });
        if (missing.isEmpty()) return;
        entityManagerService.entityManagerTran(eruptClass, em -> {
            String table = persister(em, eruptClass).getTableName();
            var ddlTypes = em.getEntityManagerFactory().unwrap(SessionFactoryImplementor.class).getTypeConfiguration().getDdlTypeRegistry();
            em.unwrap(Session.class).doWork(connection -> {
                try (Statement statement = connection.createStatement()) {
                    for (Map.Entry<String, ExtendColumnType> it : missing.entrySet()) {
                        ExtendColumnType type = it.getValue();
                        statement.execute("alter table " + table + " add " + column(it.getKey()) + " "
                                + ddlTypes.getTypeName(type.getSqlType(), type.getLength(), type.getPrecision(), type.getScale()));
                    }
                }
            });
        });
    }

    private static String column(String name) {
        if (!COLUMN.matcher(name).matches()) throw new IllegalArgumentException("Illegal extension column → " + name);
        return name;
    }

    private static AbstractEntityPersister persister(EntityManager em, Class<?> eruptClass) {
        return (AbstractEntityPersister) em.getEntityManagerFactory().unwrap(SessionFactoryImplementor.class)
                .getMappingMetamodel().getEntityDescriptor(eruptClass);
    }

}
