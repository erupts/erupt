package xyz.erupt.upms.model.data_proxy;

import jakarta.annotation.Resource;
import jakarta.persistence.Transient;
import org.springframework.stereotype.Service;
import xyz.erupt.annotation.fun.DataProxy;
import xyz.erupt.core.exception.EruptWebApiRuntimeException;
import xyz.erupt.core.i18n.I18nTranslate;
import xyz.erupt.jpa.dao.EruptDao;
import xyz.erupt.upms.model.EruptMenu;
import xyz.erupt.upms.model.EruptRole;
import xyz.erupt.upms.model.EruptUserByRoleView;
import xyz.erupt.upms.service.UpmsAdminScopeService;

import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;


/**
 * @author YuePeng
 * date 2022/9/1 22:30
 */
@Service
public class EruptRoleDataProxy implements DataProxy<EruptRole> {

    private static final String STORED_USERS = "select u.id from EruptRole r join r.users u where r.id = :id";

    private static final String STORED_MENUS = "select m.id from EruptRole r join r.menus m where r.id = :id";

    private static final String USER_ORGS = "select u.eruptOrg.id from EruptUser u where u.id in :ids";

    @Resource
    @Transient
    private EruptDao eruptDao;

    @Resource
    @Transient
    private UpmsAdminScopeService adminScopeService;

    @Override
    public void beforeAdd(EruptRole eruptRole) {
        Integer max = (Integer) eruptDao.lambdaQuery(EruptRole.class).max(EruptRole::getSort);
        eruptRole.setSort(null == max ? 10 : max + 10);
    }

    /**
     * A narrowed administrator changes the members of a role they may hand out, and only those of
     * the organizations they manage: the member tab is another way to give or take away a role.
     */
    @Override
    public void beforeUpdate(EruptRole eruptRole) {
        Set<Long> orgs = adminScopeService.orgs();
        Set<Long> roles = adminScopeService.roles();
        if (null == orgs && null == roles) return;
        // what a role opens is beyond a narrowed administrator: through a role they hold, they would widen their own reach
        Set<Long> storedMenus = new HashSet<>(adminScopeService.committed(STORED_MENUS, Long.class, "id", eruptRole.getId()));
        Set<Long> submittedMenus = null == eruptRole.getMenus() ? Set.of() : eruptRole.getMenus().stream().map(EruptMenu::getId).collect(Collectors.toSet());
        if (!storedMenus.equals(submittedMenus)) {
            throw new EruptWebApiRuntimeException(I18nTranslate.$translate("upms.admin_scope.menu"));
        }
        Set<Long> stored = new HashSet<>(adminScopeService.committed(STORED_USERS, Long.class, "id", eruptRole.getId()));
        Set<Long> submitted = null == eruptRole.getUsers() ? new HashSet<>() : eruptRole.getUsers().stream().map(EruptUserByRoleView::getId).collect(Collectors.toSet());
        Set<Long> changed = new HashSet<>(submitted);
        changed.removeAll(stored);
        stored.stream().filter(it -> !submitted.contains(it)).forEach(changed::add);
        if (changed.isEmpty()) return;
        adminScopeService.requireRoles(List.of(eruptRole.getId()));
        List<Long> memberOrgs = adminScopeService.committed(USER_ORGS, Long.class, "ids", changed);
        // a member without an organization drops out of the inner join: count it as beyond reach
        if (memberOrgs.size() < changed.size()) adminScopeService.requireOrg(null);
        memberOrgs.forEach(adminScopeService::requireOrg);
    }

}
