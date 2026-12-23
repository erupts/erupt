package xyz.erupt.jpa.service;

import jakarta.annotation.Resource;
import jakarta.persistence.EntityManager;
import jakarta.persistence.Tuple;
import org.hibernate.Session;
import org.hibernate.dialect.Dialect;
import org.hibernate.engine.spi.SessionFactoryImplementor;
import org.hibernate.persister.entity.AbstractEntityPersister;
import org.hibernate.type.SqlTypes;
import org.hibernate.type.descriptor.sql.spi.DdlTypeRegistry;
import org.springframework.stereotype.Service;
import xyz.erupt.core.extend.ExtendColumn;
import xyz.erupt.core.extend.ExtendColumnType;
import xyz.erupt.core.extend.ExtendStore;
import xyz.erupt.core.view.EruptFieldModel;
import xyz.erupt.core.view.EruptModel;
import xyz.erupt.jpa.constant.SqlLang;
import xyz.erupt.jpa.dao.EruptJpaUtils;

import java.sql.*;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * Extension columns: the columns added to a model's own table for the fields an administrator added
 * to it at runtime (erupt-designer extend mode). Lists, search and sorting read them in the list hql
 * ({@link EruptJpaUtils#extendColumn}); this service reads and writes them for one record and adds them.
 * <p>
 * Every statement is built from the model's mapping, column names checked to be plain identifiers and
 * the keywords of {@link SqlLang}; the dialect words the ddl, and values are always bound, never
 * written into the sql.
 *
 * @author YuePeng
 * date 2026-12-09
 */
@Service
public class EruptExtendColumnService {

    private static final Pattern COLUMN = Pattern.compile("[A-Za-z][A-Za-z0-9_]{0,62}");

    private static final String ID = "id";

    @Resource
    private EntityManagerService entityManagerService;

    // The values of the record's added fields, keyed by field name
    @SuppressWarnings("SqlSourceToSinkFlow")
    public Map<String, Object> read(EruptModel eruptModel, Object id) {
        List<EruptFieldModel> fields = eruptModel.getEruptFieldModels().stream().filter(EruptFieldModel::isExtend).toList();
        if (fields.isEmpty()) return Map.of();
        String name = eruptModel.getEruptName();
        String hql = SqlLang.SELECT + fields.stream().map(it -> EruptJpaUtils.extendColumn(eruptModel, it) + SqlLang.AS + it.getFieldName())
                .collect(Collectors.joining(SqlLang.COMMA)) + SqlLang.FROM + name + SqlLang.AS + name
                + SqlLang.WHERE + name + SqlLang.DOT + EruptJpaUtils.legalPath(eruptModel.getErupt().primaryKeyCol())
                + SqlLang.EQ + SqlLang.NAMED_PARAM + ID;
        return entityManagerService.getEntityManager(eruptModel.getClazz(), em -> {
            Map<String, Object> values = new LinkedHashMap<>();
            em.createQuery(hql, Tuple.class).setParameter(ID, id).getResultList().stream().findFirst()
                    .ifPresent(row -> fields.forEach(it -> values.put(it.getFieldName(), row.get(it.getFieldName()))));
            return values;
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
            String sql = SqlLang.UPDATE + persister.getTableName() + SqlLang.SET
                    + fields.stream().map(it -> column(it.getFieldName()) + SqlLang.EQ + SqlLang.PARAM).collect(Collectors.joining(SqlLang.COMMA))
                    + SqlLang.WHERE + persister.getIdentifierColumnNames()[0] + SqlLang.EQ + SqlLang.PARAM;
            em.unwrap(Session.class).doWork(connection -> {
                try (PreparedStatement statement = connection.prepareStatement(sql)) {
                    int index = 1;
                    for (EruptFieldModel field : fields) {
                        Object value = values.get(field.getFieldName());
                        if (null == value) {
                            statement.setNull(index++, sqlType(ExtendColumnType.of(field.getField().getType())));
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

    // The table, the database as it names itself, and what adding a column to it costs there
    public ExtendStore store(Class<?> eruptClass) {
        ExtendStore[] store = new ExtendStore[1];
        entityManagerService.entityManagerTran(eruptClass, em -> {
            String table = persister(em, eruptClass).getTableName();
            em.unwrap(Session.class).doWork(connection -> {
                DatabaseMetaData meta = connection.getMetaData();
                store[0] = new ExtendStore(table, meta.getDatabaseProductName() + " " + meta.getDatabaseProductVersion(),
                        addCost(meta.getDatabaseProductName(), meta.getDatabaseProductVersion()));
            });
        });
        return store[0];
    }

    private static final Pattern VERSION = Pattern.compile("(\\d+)\\.(\\d+)\\.(\\d+)");

    private static final Pattern MARIADB_VERSION = Pattern.compile(VERSION.pattern() + "-mariadb", Pattern.CASE_INSENSITIVE);

    /**
     * What adding a nullable column without a default costs: a change of the definition alone on
     * PostgreSQL, Oracle, SQL Server and SQLite, and on MySQL from 8.0.12 and MariaDB from 10.3.2
     * (instant add); before those MySQL and MariaDB rebuild the table. Not known for anything else.
     */
    public static ExtendStore.Cost addCost(String product, String version) {
        String name = product.toLowerCase();
        Matcher mariadb = MARIADB_VERSION.matcher(version);
        // MariaDB behind the MySQL driver calls itself MySQL, its own version inside the version text
        if (mariadb.find()) return since(mariadb, 10, 3, 2) ? ExtendStore.Cost.METADATA : ExtendStore.Cost.REWRITE;
        Matcher plain = VERSION.matcher(version);
        if (name.contains("mariadb") || name.contains("mysql")) {
            if (!plain.find()) return ExtendStore.Cost.UNKNOWN;
            boolean instant = name.contains("mariadb") ? since(plain, 10, 3, 2) : since(plain, 8, 0, 12);
            return instant ? ExtendStore.Cost.METADATA : ExtendStore.Cost.REWRITE;
        }
        return Stream.of("postgresql", "oracle", "microsoft sql server", "sqlite").anyMatch(name::contains)
                ? ExtendStore.Cost.METADATA : ExtendStore.Cost.UNKNOWN;
    }

    private static boolean since(Matcher version, int... least) {
        for (int i = 0; i < least.length; i++) {
            int part = Integer.parseInt(version.group(i + 1));
            if (part != least[i]) return part > least[i];
        }
        return true;
    }

    // Every row of the table, counted: what a rewrite of it has to move
    @SuppressWarnings("SqlSourceToSinkFlow")
    public long rows(Class<?> eruptClass) {
        long[] rows = new long[1];
        entityManagerService.entityManagerTran(eruptClass, em -> {
            // shortcut: an exact count scans a big table; switch to the database's own statistics if that gets slow
            String sql = SqlLang.SELECT + SqlLang.COUNT_ALL + SqlLang.FROM + persister(em, eruptClass).getTableName();
            em.unwrap(Session.class).doWork(connection -> {
                try (Statement statement = connection.createStatement(); ResultSet rs = statement.executeQuery(sql)) {
                    if (rs.next()) rows[0] = rs.getLong(1);
                }
            });
        });
        return rows[0];
    }

    // The columns the model's table has, lower case, each with the kind it reads as and whether the entity maps it
    @SuppressWarnings("SqlSourceToSinkFlow")
    public List<ExtendColumn> columns(Class<?> eruptClass) {
        List<ExtendColumn> columns = new ArrayList<>();
        entityManagerService.entityManagerTran(eruptClass, em -> {
            AbstractEntityPersister persister = persister(em, eruptClass);
            Set<String> mapped = new HashSet<>();
            Stream.concat(Arrays.stream(persister.getIdentifierColumnNames()), Arrays.stream(persister.getPropertyNames())
                            .flatMap(it -> Arrays.stream(persister.getPropertyColumnNames(it))))
                    // the mapping may hold a name in the dialect's quotes; the table's metadata never does
                    .filter(Objects::nonNull).forEach(it -> mapped.add(it.replaceAll("[`\"\\[\\]]", "").toLowerCase()));
            String sql = SqlLang.SELECT + SqlLang.ALL + SqlLang.FROM + persister.getTableName() + SqlLang.WHERE + SqlLang.ALWAYS_FALSE;
            em.unwrap(Session.class).doWork(connection -> {
                try (Statement statement = connection.createStatement(); ResultSet rs = statement.executeQuery(sql)) {
                    ResultSetMetaData meta = rs.getMetaData();
                    for (int i = 1; i <= meta.getColumnCount(); i++) {
                        String name = meta.getColumnName(i).toLowerCase();
                        columns.add(new ExtendColumn(name, type(meta.getColumnType(i)), mapped.contains(name)));
                    }
                }
            });
        });
        return columns;
    }

    // Add the columns the table does not have yet; one that exists is left as it is, so adding is safe to repeat
    @SuppressWarnings("SqlSourceToSinkFlow")
    public void addColumns(Class<?> eruptClass, Map<String, ExtendColumnType> columns) {
        Set<String> existing = this.columns(eruptClass).stream().map(ExtendColumn::name).collect(Collectors.toSet());
        Map<String, ExtendColumnType> missing = new LinkedHashMap<>();
        columns.forEach((name, type) -> {
            if (!existing.contains(column(name).toLowerCase())) missing.put(name, type);
        });
        if (missing.isEmpty()) return;
        entityManagerService.entityManagerTran(eruptClass, em -> {
            String table = persister(em, eruptClass).getTableName();
            SessionFactoryImplementor factory = em.getEntityManagerFactory().unwrap(SessionFactoryImplementor.class);
            DdlTypeRegistry ddlTypes = factory.getTypeConfiguration().getDdlTypeRegistry();
            // the dialect words the statement as its own schema update would: "add" or "add column", a closing bracket where one is due
            Dialect dialect = factory.getJdbcServices().getDialect();
            em.unwrap(Session.class).doWork(connection -> {
                try (Statement statement = connection.createStatement()) {
                    for (Map.Entry<String, ExtendColumnType> it : missing.entrySet()) {
                        statement.execute(String.join(SqlLang.SPACE, dialect.getAlterTableString(table), dialect.getAddColumnString(),
                                column(it.getKey()), ddl(it.getValue(), ddlTypes)) + dialect.getAddColumnSuffixString());
                    }
                }
            });
        });
    }

    private static String ddl(ExtendColumnType type, DdlTypeRegistry ddlTypes) {
        return switch (type) {
            case TEXT -> ddlTypes.getTypeName(Types.VARCHAR, 255L, null, null);
            case DECIMAL -> ddlTypes.getTypeName(Types.DECIMAL, null, 18, 4);
            default -> ddlTypes.getTypeName(sqlType(type), null, null, null);
        };
    }

    private static int sqlType(ExtendColumnType type) {
        return switch (type) {
            case TEXT -> Types.VARCHAR;
            // the dialect's unbounded text (text, longtext, clob, varchar(max)): nothing counted into the row size
            case LONG_TEXT -> SqlTypes.LONG32VARCHAR;
            case INTEGER -> Types.INTEGER;
            case LONG -> Types.BIGINT;
            case DECIMAL -> Types.DECIMAL;
            case BOOLEAN -> Types.BOOLEAN;
            case DATE -> Types.DATE;
            case DATE_TIME -> Types.TIMESTAMP;
        };
    }

    // the kind a column of this jdbc type reads as; null for what no added field holds (binary, json, arrays…)
    private static ExtendColumnType type(int sqlType) {
        return switch (sqlType) {
            case Types.CHAR, Types.VARCHAR, Types.NCHAR, Types.NVARCHAR -> ExtendColumnType.TEXT;
            case Types.LONGVARCHAR, Types.LONGNVARCHAR, Types.CLOB, Types.NCLOB -> ExtendColumnType.LONG_TEXT;
            case Types.TINYINT, Types.SMALLINT, Types.INTEGER -> ExtendColumnType.INTEGER;
            case Types.BIGINT -> ExtendColumnType.LONG;
            case Types.DECIMAL, Types.NUMERIC, Types.REAL, Types.FLOAT, Types.DOUBLE -> ExtendColumnType.DECIMAL;
            case Types.BOOLEAN, Types.BIT -> ExtendColumnType.BOOLEAN;
            case Types.DATE -> ExtendColumnType.DATE;
            case Types.TIMESTAMP, Types.TIMESTAMP_WITH_TIMEZONE -> ExtendColumnType.DATE_TIME;
            default -> null;
        };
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
