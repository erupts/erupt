package xyz.erupt.upms.service;

import jakarta.annotation.Resource;
import jakarta.persistence.EntityManager;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Lazy;
import org.springframework.stereotype.Service;
import xyz.erupt.core.exception.EruptWebApiRuntimeException;
import xyz.erupt.core.i18n.I18nTranslate;
import xyz.erupt.jpa.dao.EruptDao;
import xyz.erupt.upms.model.EruptUser;
import xyz.erupt.upms.spi.UpmsAdminScope;

import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.function.BiFunction;
import java.util.stream.Collectors;

/**
 * The reach of the signed-in administrator, as the {@link UpmsAdminScope} beans narrow it, and the
 * checks the user and role pages run against it. The super administrator, and every administrator
 * where no bean is registered, is never narrowed.
 *
 * @author YuePeng
 * date 2026-12-10
 */
@Service
public class UpmsAdminScopeService {

    @Lazy
    @Resource
    private EruptUserService eruptUserService;

    @Resource
    private ObjectProvider<UpmsAdminScope> adminScope;

    @Resource
    private EruptDao eruptDao;

    // the organizations the signed-in administrator manages, null when not narrowed
    public Set<Long> orgs() {
        return this.narrow(UpmsAdminScope::orgs);
    }

    // the roles the signed-in administrator may hand out, null when not narrowed
    public Set<Long> roles() {
        return this.narrow(UpmsAdminScope::roles);
    }

    // a user outside the organizations is beyond reach; one without an organization is beyond a narrowed administrator
    public void requireOrg(Long org) {
        Set<Long> orgs = this.orgs();
        if (null != orgs && (null == org || !orgs.contains(org))) {
            throw new EruptWebApiRuntimeException(I18nTranslate.$translate("upms.admin_scope.org"));
        }
    }

    // a role given or taken away must be one the administrator may hand out
    public void requireRoles(Collection<Long> changed) {
        Set<Long> roles = this.roles();
        if (null != roles && !roles.containsAll(changed)) {
            throw new EruptWebApiRuntimeException(I18nTranslate.$translate("upms.admin_scope.role"));
        }
    }

    /**
     * A query over the committed rows. By beforeUpdate the edited entity already carries the submitted
     * values, and any query in its own session may have flushed them: the stored state is read apart.
     */
    public <T> List<T> committed(String jpql, Class<T> type, String param, Object value) {
        try (EntityManager em = this.committedEntityManager()) {
            return em.createQuery(jpql, type).setParameter(param, value).getResultList();
        }
    }

    // the condition of an erupt query narrowed to the given ids; null when not narrowed
    public static String in(String path, Set<Long> ids) {
        if (null == ids) return null;
        // an empty list is not valid JPQL; no row has id -1
        if (ids.isEmpty()) return path + " = -1";
        return path + " in (" + ids.stream().filter(Objects::nonNull).map(String::valueOf).collect(Collectors.joining(",")) + ")";
    }

    // what every bean leaves together: a bean answering null does not narrow
    private Set<Long> narrow(BiFunction<UpmsAdminScope, EruptUser, Set<Long>> reach) {
        if (null == adminScope.getIfAvailable()) return null;
        Long uid = eruptUserService.getCurrentUid();
        if (null == uid) return null;
        // the stored administrator: on their own edit the session's row already carries the submitted roles
        try (EntityManager em = this.committedEntityManager()) {
            EruptUser admin = em.find(EruptUser.class, uid);
            if (null == admin || Boolean.TRUE.equals(admin.getIsAdmin())) return null;
            Set<Long> narrowed = null;
            for (UpmsAdminScope scope : adminScope) {
                Set<Long> ids = reach.apply(scope, admin);
                if (null == ids) continue;
                if (null == narrowed) narrowed = new HashSet<>(ids);
                else narrowed.retainAll(ids);
            }
            return narrowed;
        }
    }

    private EntityManager committedEntityManager() {
        return eruptDao.getEntityManager().getEntityManagerFactory().createEntityManager();
    }

}
