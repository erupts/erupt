package xyz.erupt.test.core;

import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import org.hibernate.Session;
import org.hibernate.SessionFactory;
import org.hibernate.boot.MetadataSources;
import org.hibernate.boot.registry.StandardServiceRegistry;
import org.hibernate.boot.registry.StandardServiceRegistryBuilder;
import org.hibernate.engine.spi.SessionFactoryImplementor;
import org.hibernate.persister.entity.AbstractEntityPersister;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Spike for runtime extension fields kept as extra columns of the model's own table: the entity maps only its
 * annotated fields, the extension columns are added by DDL at runtime, read through HQL's column() function
 * (select / where / order by / aggregate / group by, the shapes EruptJpaDao builds) and written by a native
 * update in the same transaction as persist / merge.
 * <p>
 * H2 runs always, in erupt's own H2 settings (MySQL mode, quoted identifiers) and in PostgreSQL mode. Real
 * PostgreSQL / MySQL run only when ERUPT_TEST_DATABASES is set, with the PG* and MYSQL_* variables as in
 * erupt-cloud-node-lite's DatabaseTest.
 */
class ExtColumnHqlTest {

    static final String E = "ExtColCustomer";

    @Entity(name = E)
    @Table(name = "ext_col_customer")
    static class ExtColCustomer {

        @Id
        @GeneratedValue
        Long id;

        String name;

        ExtColCustomer() {
        }

        ExtColCustomer(String name) {
            this.name = name;
        }
    }

    @Test
    void h2MysqlModeQuoted() {
        scenario(h2("MODE=MySQL;CASE_INSENSITIVE_IDENTIFIERS=TRUE;DATABASE_TO_LOWER=TRUE"), true);
    }

    @Test
    void h2PostgresMode() {
        scenario(h2("MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DEFAULT_NULL_ORDERING=HIGH"), false);
    }

    @Test
    @EnabledIfEnvironmentVariable(named = "ERUPT_TEST_DATABASES", matches = ".+")
    void postgres() {
        scenario(settings("jdbc:postgresql://" + env("PGHOST", "127.0.0.1") + ":" + env("PGPORT", "5432") + "/" + env("PGDATABASE", "erupt"),
                env("PGUSER", "postgres"), env("PGPASSWORD", "")), false);
    }

    @Test
    @EnabledIfEnvironmentVariable(named = "ERUPT_TEST_DATABASES", matches = ".+")
    void mysql() {
        scenario(settings("jdbc:mysql://" + env("MYSQL_HOST", "127.0.0.1") + ":" + env("MYSQL_PORT", "3306") + "/" + env("MYSQL_DATABASE", "erupt"),
                env("MYSQL_USER", "root"), env("MYSQL_PASSWORD", "")), true);
    }

    private static Map<String, Object> h2(String mode) {
        return settings("jdbc:h2:mem:ext-col-" + System.nanoTime() + ";DB_CLOSE_DELAY=-1;" + mode, "sa", "");
    }

    private static Map<String, Object> settings(String url, String user, String password) {
        Map<String, Object> settings = new HashMap<>();
        settings.put("jakarta.persistence.jdbc.url", url);
        settings.put("jakarta.persistence.jdbc.user", user);
        settings.put("jakarta.persistence.jdbc.password", password);
        settings.put("hibernate.hbm2ddl.auto", "create-drop");
        return settings;
    }

    private static String env(String name, String fallback) {
        return Optional.ofNullable(System.getenv(name)).orElse(fallback);
    }

    private void scenario(Map<String, Object> settings, boolean quoted) {
        // erupt's HibernateConfig: quoted identifiers on H2, never on column definitions
        settings.put("hibernate.globally_quoted_identifiers", quoted);
        settings.put("hibernate.globally_quoted_identifiers_skip_column_definitions", true);
        StandardServiceRegistry registry = new StandardServiceRegistryBuilder().applySettings(settings).build();
        try (SessionFactory sf = new MetadataSources(registry).addAnnotatedClass(ExtColCustomer.class).buildMetadata().buildSessionFactory()) {
            // the table name as the mapping renders it (quoted or not), which the runtime DDL and native writes reuse
            String table = ((AbstractEntityPersister) sf.unwrap(SessionFactoryImplementor.class)
                    .getMappingMetamodel().getEntityDescriptor(ExtColCustomer.class)).getTableName();
            run(sf, s -> s.doReturningWork(c -> {
                try (var st = c.createStatement()) {
                    st.execute("alter table " + table + " add x_level varchar(32)");
                    st.execute("alter table " + table + " add x_amount decimal(18,2)");
                    st.execute("alter table " + table + " add x_sign date");
                }
                return null;
            }));

            // add: persist the mapped part, then the extension columns in the same transaction
            Long a = add(sf, table, "Alpha", "A", "300.50", LocalDate.of(2026, 1, 10));
            Long b = add(sf, table, "Beta", "B", "120.00", LocalDate.of(2026, 3, 5));
            Long c = add(sf, table, "Gamma", "A", "80.25", null);
            add(sf, table, "Delta", null, null, null);

            // edit: a merge of a detached entity updates mapped columns only and leaves the extension columns alone
            ExtColCustomer detached = run(sf, s -> s.find(ExtColCustomer.class, a));
            detached.name = "Alpha 2";
            run(sf, s -> s.merge(detached));
            Map<String, Object> row = readExt(sf, table, a);
            assertEquals("A", row.get("x_level"));
            assertEquals(0, new BigDecimal("300.50").compareTo(new BigDecimal(String.valueOf(row.get("x_amount")))));

            // list: the shape of EruptJpaDao.queryEruptList, alias = entity name, select new map(...)
            String cols = "new map(" + E + ".id as id, " + E + ".name as name, column(" + E + ".x_level as String) as x_level, "
                    + "column(" + E + ".x_amount as BigDecimal) as x_amount, column(" + E + ".x_sign as LocalDate) as x_sign)";
            List<Map<String, Object>> list = maps(sf, "select " + cols + " from " + E + " as " + E
                    + " where column(" + E + ".x_level as String) = :lv order by column(" + E + ".x_amount as BigDecimal) desc", Map.of("lv", "A"));
            assertEquals(List.of(a, c), list.stream().map(it -> ((Number) it.get("id")).longValue()).toList());
            assertEquals("Alpha 2", list.get(0).get("name"));
            assertEquals("A", list.get(0).get("x_level"));
            assertEquals(0, new BigDecimal("300.50").compareTo((BigDecimal) list.get(0).get("x_amount")));
            assertEquals(LocalDate.of(2026, 1, 10), list.get(0).get("x_sign"));

            // the other condition shapes erupt's search builds: like, in, range, is null
            assertIds(sf, List.of(b), "column(" + E + ".x_level as String) like :p", Map.of("p", "%B%"));
            assertIds(sf, List.of(a, b), "column(" + E + ".x_level as String) in (:p) and column(" + E + ".x_amount as BigDecimal) > :min",
                    Map.of("p", List.of("A", "B"), "min", new BigDecimal("100")));
            assertIds(sf, List.of(b), "column(" + E + ".x_sign as LocalDate) between :from and :to",
                    Map.of("from", LocalDate.of(2026, 2, 1), "to", LocalDate.of(2026, 12, 31)));
            assertEquals(1, count(sf, "column(" + E + ".x_level as String) is null"));
            assertEquals(2, count(sf, "column(" + E + ".x_level as String) = 'A'"));

            // totals: the shape of EruptJpaDao.queryEruptAggregate
            Map<String, Object> total = maps(sf, "select new map(sum(column(" + E + ".x_amount as BigDecimal)) as a0, count(distinct column("
                    + E + ".x_level as String)) as a1) from " + E + " as " + E, Map.of()).get(0);
            assertEquals(0, new BigDecimal("500.75").compareTo((BigDecimal) total.get("a0")));
            assertEquals(2L, ((Number) total.get("a1")).longValue());

            // grouping, as a report on an extension field would
            List<Map<String, Object>> groups = maps(sf, "select new map(column(" + E + ".x_level as String) as k, count(*) as n) from "
                    + E + " as " + E + " where column(" + E + ".x_level as String) is not null group by column(" + E
                    + ".x_level as String) order by column(" + E + ".x_level as String)", Map.of());
            assertEquals(List.of("A", "B"), groups.stream().map(it -> it.get("k")).toList());
            assertEquals(2L, ((Number) groups.get(0).get("n")).longValue());
        }
    }

    private static Long add(SessionFactory sf, String table, String name, String level, String amount, LocalDate sign) {
        return run(sf, s -> {
            ExtColCustomer entity = new ExtColCustomer(name);
            s.persist(entity);
            s.flush();
            s.createNativeQuery("update " + table + " set x_level = :level, x_amount = :amount, x_sign = :sign where id = :id", Object.class)
                    .setParameter("level", level, String.class)
                    .setParameter("amount", null == amount ? null : new BigDecimal(amount), BigDecimal.class)
                    .setParameter("sign", sign, LocalDate.class)
                    .setParameter("id", entity.id)
                    .executeUpdate();
            return entity.id;
        });
    }

    // the read of one record: em.find carries the mapped part, a native select by key the extension columns
    @SuppressWarnings("unchecked")
    private static Map<String, Object> readExt(SessionFactory sf, String table, Long id) {
        Object[] row = run(sf, s -> (Object[]) s.createNativeQuery("select x_level, x_amount, x_sign from " + table + " where id = :id", Object[].class)
                .setParameter("id", id).getSingleResult());
        Map<String, Object> map = new HashMap<>();
        map.put("x_level", row[0]);
        map.put("x_amount", row[1]);
        map.put("x_sign", row[2]);
        return map;
    }

    private static void assertIds(SessionFactory sf, List<Long> ids, String where, Map<String, Object> params) {
        List<Map<String, Object>> rows = maps(sf, "select new map(" + E + ".id as id) from " + E + " as " + E + " where " + where
                + " order by " + E + ".id", params);
        assertEquals(ids, rows.stream().map(it -> ((Number) it.get("id")).longValue()).toList(), where);
    }

    private static long count(SessionFactory sf, String where) {
        return run(sf, s -> s.createQuery("select count(*) from " + E + " as " + E + " where " + where, Long.class).getSingleResult());
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private static List<Map<String, Object>> maps(SessionFactory sf, String hql, Map<String, Object> params) {
        return run(sf, s -> {
            var query = s.createQuery(hql, Map.class);
            params.forEach((k, v) -> {
                if (v instanceof List<?> l) query.setParameterList(k, l);
                else query.setParameter(k, v);
            });
            return (List) query.getResultList();
        });
    }

    private static <T> T run(SessionFactory sf, Function<Session, T> work) {
        return sf.fromTransaction(work);
    }

}
