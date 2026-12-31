package xyz.erupt.upms.model.data_proxy;

import jakarta.annotation.Resource;
import org.apache.commons.lang3.StringUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import xyz.erupt.annotation.exception.EruptException;
import xyz.erupt.annotation.fun.DataProxy;
import xyz.erupt.core.exception.EruptApiErrorTip;
import xyz.erupt.core.exception.EruptWebApiRuntimeException;
import xyz.erupt.core.i18n.I18nTranslate;
import xyz.erupt.core.view.R;
import xyz.erupt.upms.helper.UpmsSecurityHelper;
import xyz.erupt.upms.model.EruptUser;
import xyz.erupt.jpa.dao.EruptDao;
import xyz.erupt.upms.model.EruptRole;
import xyz.erupt.upms.service.EruptUserService;
import xyz.erupt.upms.service.UpmsAdminScopeService;
import xyz.erupt.upms.spi.LoginPolicy;

import java.util.*;
import java.util.stream.Collectors;

/**
 * @author YuePeng
 * date 2022/1/9 01:02
 */
@Component
public class EruptUserDataProxy implements DataProxy<EruptUser> {

    @Resource
    private EruptUserService eruptUserService;

    @Resource
    private UpmsAdminScopeService adminScopeService;

    @Resource
    private EruptDao eruptDao;

    private static final String STORED_ORG = "select u.eruptOrg.id from EruptUser u where u.id = :id";

    private static final String STORED_ROLES = "select r.id from EruptUser u join u.roles r where u.id = :id";

    // A password set from the admin table goes through the same policies as a self-service change
    @Autowired(required = false)
    private List<LoginPolicy> loginPolicies = Collections.emptyList();

    @Override
    public void validate(EruptUser eruptUser) throws EruptException {
        if (eruptUser.getEruptPost() != null && eruptUser.getEruptOrg() == null)
            throw new EruptException(I18nTranslate.$translate("upms.position_no_org"));
        EruptUser curr = eruptUserService.getCurrentEruptUser();
        if (eruptUser.getIsAdmin()) {
            if (null == curr.getIsAdmin() || !curr.getIsAdmin()) {
                throw new EruptException(I18nTranslate.$translate("upms.not_super_admin-unable_add"));
            }
        }
        // a narrowed administrator: the user lands, and stays, inside the organizations they manage
        adminScopeService.requireOrg(null == eruptUser.getEruptOrg() ? null : eruptUser.getEruptOrg().getId());
        if (null != eruptUser.getId()) adminScopeService.requireOrg(this.storedOrg(eruptUser.getId()));
    }

    @Override
    public void beforeUpdate(EruptUser eruptUser) {
        Set<Long> assignable = adminScopeService.roles();
        if (null == assignable) return;
        Set<Long> stored = new HashSet<>(adminScopeService.committed(STORED_ROLES, Long.class, "id", eruptUser.getId()));
        Set<Long> submitted = null == eruptUser.getRoles() ? new HashSet<>() : eruptUser.getRoles().stream().map(EruptRole::getId).collect(Collectors.toSet());
        // the roles beyond the administrator's reach are not offered, so the form never sends them: they stay as stored
        Set<Long> kept = stored.stream().filter(it -> !assignable.contains(it)).collect(Collectors.toSet());
        Set<Long> changed = new HashSet<>(submitted);
        changed.removeAll(stored);
        stored.stream().filter(it -> !submitted.contains(it) && assignable.contains(it)).forEach(changed::add);
        changed.removeAll(kept);
        // nobody hands themselves a role
        if (!changed.isEmpty() && Objects.equals(eruptUser.getId(), eruptUserService.getCurrentUid())) {
            throw new EruptWebApiRuntimeException(I18nTranslate.$translate("upms.admin_scope.self"));
        }
        adminScopeService.requireRoles(changed);
        if (!kept.isEmpty()) {
            Set<EruptRole> roles = null == eruptUser.getRoles() ? new HashSet<>() : new HashSet<>(eruptUser.getRoles());
            kept.stream().filter(it -> roles.stream().noneMatch(role -> it.equals(role.getId()))).forEach(it -> roles.add(eruptDao.getEntityManager().getReference(EruptRole.class, it)));
            eruptUser.setRoles(roles);
        }
    }

    @Override
    public void beforeDelete(EruptUser eruptUser) {
        adminScopeService.requireOrg(this.storedOrg(eruptUser.getId()));
    }

    private Long storedOrg(Long id) {
        return adminScopeService.committed(STORED_ORG, Long.class, "id", id).stream().filter(Objects::nonNull).findFirst().orElse(null);
    }

    @Override
    public void beforeAdd(EruptUser eruptUser) {
        if (StringUtils.isBlank(eruptUser.getPasswordA())) {
            throw new EruptApiErrorTip(R.Status.WARNING, I18nTranslate.$translate("upms.pwd_required"), R.PromptWay.MESSAGE);
        }
        if (eruptUser.getPasswordA().equals(eruptUser.getPasswordB())) {
            for (LoginPolicy policy : loginPolicies) {
                String violation = policy.validateNewPassword(eruptUser, eruptUser.getPasswordA());
                if (null != violation) throw new EruptWebApiRuntimeException(violation);
            }
            UpmsSecurityHelper.applyPassword(eruptUser, eruptUser.getPasswordA(), eruptUser.getEncrypt());
            if (null != eruptUser.getRoles()) adminScopeService.requireRoles(eruptUser.getRoles().stream().map(EruptRole::getId).toList());
        } else {
            throw new EruptWebApiRuntimeException(I18nTranslate.$translate("upms.pwd_two_inconsistent"));
        }
    }

}