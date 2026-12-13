package xyz.erupt.jpa.config;

import jakarta.annotation.Resource;
import org.hibernate.jpa.boot.spi.IntegratorProvider;
import org.springframework.boot.autoconfigure.orm.jpa.HibernatePropertiesCustomizer;
import org.springframework.core.env.PropertyResolver;
import org.springframework.jdbc.support.JdbcUtils;
import org.springframework.jdbc.support.MetaDataAccessException;
import org.springframework.stereotype.Component;
import xyz.erupt.jpa.support.CommentIntegrator;
import xyz.erupt.jpa.support.EnumColumnIntegrator;
import xyz.erupt.jpa.support.TenantColumnIntegrator;

import javax.sql.DataSource;
import java.sql.DatabaseMetaData;
import java.util.Arrays;
import java.util.Map;

/**
 * @author YuePeng
 * date 2022/8/3 21:48
 */
@Component
public class HibernateConfig implements HibernatePropertiesCustomizer {

    public static final String QUOTED_IDENTIFIERS = "spring.jpa.properties.hibernate.globally_quoted_identifiers";

    @Resource
    private DataSource dataSource;

    @Resource
    private CommentIntegrator commentIntegrator;

    @Resource
    private EnumColumnIntegrator enumColumnIntegrator;

    @Resource
    private TenantColumnIntegrator tenantColumnIntegrator;

    @Override
    public void customize(Map<String, Object> hibernateProperties) {
        hibernateProperties.put("hibernate.use_sql_comments", true);
        //set in spring.jpa.properties it is in the map already; otherwise H2 is quoted (see isH2)
        hibernateProperties.computeIfAbsent("hibernate.globally_quoted_identifiers", k -> isH2(url()));
        //globally quoted identifiers otherwise quote a columnDefinition as well, and a quoted
        //type name reads as a domain the database has never heard of
        hibernateProperties.put("hibernate.globally_quoted_identifiers_skip_column_definitions", true);
        hibernateProperties.put("hibernate.integrator_provider",
                (IntegratorProvider) () -> Arrays.asList(commentIntegrator, enumColumnIntegrator, tenantColumnIntegrator));
    }

    /**
     * Whether identifiers are quoted: as configured, else on H2 only, which reads columns such as
     * {@code value} as keywords and could not start erupt unquoted. Other databases keep Hibernate's
     * default, so a schema already created unquoted (Oracle upper-cases it) is still found.
     */
    public static boolean quotedIdentifiers(PropertyResolver env, String url) {
        return env.getProperty(QUOTED_IDENTIFIERS, Boolean.class, isH2(url));
    }

    private static boolean isH2(String url) {
        return null != url && url.startsWith("jdbc:h2:");
    }

    //the url the pool connects to, an embedded database Spring Boot made up included
    private String url() {
        try {
            return JdbcUtils.extractDatabaseMetaData(dataSource, DatabaseMetaData::getURL);
        } catch (MetaDataAccessException e) {
            return null;
        }
    }

}
