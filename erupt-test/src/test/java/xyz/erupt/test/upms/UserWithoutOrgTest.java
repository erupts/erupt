package xyz.erupt.test.upms;

import com.google.gson.JsonObject;
import jakarta.annotation.Resource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import xyz.erupt.core.config.GsonFactory;
import xyz.erupt.core.context.MetaContext;
import xyz.erupt.core.exception.EruptWebApiRuntimeException;
import xyz.erupt.core.i18n.I18nTranslate;
import xyz.erupt.core.module.MetaUserinfo;
import xyz.erupt.core.service.EruptCoreService;
import xyz.erupt.core.service.EruptModifyService;
import xyz.erupt.core.view.EruptModel;
import xyz.erupt.test.EruptApplicationTests;
import xyz.erupt.upms.constant.EruptReqHeaderConst;
import xyz.erupt.upms.constant.SessionKey;
import xyz.erupt.upms.model.EruptOrg;
import xyz.erupt.upms.model.EruptUser;
import xyz.erupt.upms.model.data_proxy.EruptUserDataProxy;
import xyz.erupt.upms.service.EruptSessionService;

import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

/**
 * A user of no organization is edited and deleted like any other, but stays beyond an administrator narrowed to some
 * organizations.
 */
class UserWithoutOrgTest extends EruptApplicationTests {

    @Resource
    private EruptModifyService eruptModifyService;

    @Resource
    private EruptUserDataProxy eruptUserDataProxy;

    @Resource
    private EruptSessionService sessionService;

    @Resource
    private TransactionTemplate transactionTemplate;

    private EruptUser loner, admin;

    @BeforeEach
    void setUp() {
        loner = this.user();
        admin = this.user();
    }

    @AfterEach
    void cleanUp() {
        MetaContext.remove();
        RequestContextHolder.resetRequestAttributes();
        StandInAdminScope.ORGS.remove(admin.getId());
        transactionTemplate.executeWithoutResult(tx -> List.of(loner, admin).forEach(it -> {
            EruptUser stored = eruptDao.getEntityManager().find(EruptUser.class, it.getId());
            if (null != stored) eruptDao.delete(stored);
        }));
    }

    @Test
    void anAdministratorOfEverythingEditsAndDeletesOne() {
        this.logIn();
        EruptModel model = EruptCoreService.getErupt(EruptUser.class.getSimpleName());
        JsonObject data = new JsonObject();
        data.addProperty("id", loner.getId());
        data.addProperty("account", loner.getAccount());
        data.addProperty("name", "renamed");
        data.addProperty("status", true);
        data.addProperty("isAdmin", false);
        data.addProperty("encrypt", true);
        transactionTemplate.executeWithoutResult(tx -> eruptModifyService.updateEruptData(model, data));
        assertEquals("renamed", this.stored().getName());
        transactionTemplate.executeWithoutResult(tx -> eruptModifyService.deleteEruptData(model, List.of(loner.getId()), true));
        assertNull(this.stored());
    }

    @Test
    void aNarrowedAdministratorDoesNotReachOne() {
        this.logIn();
        StandInAdminScope.ORGS.put(admin.getId(), Set.of(1L));
        String refused = I18nTranslate.$translate("upms.admin_scope.org");
        assertEquals(refused, assertThrows(EruptWebApiRuntimeException.class, () -> eruptUserDataProxy.beforeDelete(loner)).getMessage());
        assertEquals(refused, assertThrows(EruptWebApiRuntimeException.class, () -> eruptUserDataProxy.validate(loner)).getMessage());
        // moved into an organization of theirs on the form, but stored without one
        EruptOrg org = new EruptOrg();
        org.setId(1L);
        loner.setEruptOrg(org);
        assertEquals(refused, assertThrows(EruptWebApiRuntimeException.class, () -> eruptUserDataProxy.validate(loner)).getMessage());
        loner.setEruptOrg(null);
    }

    private void logIn() {
        String token = UUID.randomUUID().toString();
        MetaUserinfo info = new MetaUserinfo();
        info.setId(admin.getId());
        info.setAccount(admin.getAccount());
        sessionService.put(SessionKey.USER_INFO + token, GsonFactory.getGson().toJson(info), 10, TimeUnit.MINUTES);
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader(EruptReqHeaderConst.ERUPT_HEADER_TOKEN, token);
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
        MetaContext.registerToken(token);
    }

    private EruptUser stored() {
        return transactionTemplate.execute(tx -> eruptDao.getEntityManager().find(EruptUser.class, loner.getId()));
    }

    private EruptUser user() {
        return transactionTemplate.execute(tx -> {
            EruptUser user = new EruptUser();
            user.setAccount("loner-" + UUID.randomUUID());
            user.setName("loner");
            user.setIsAdmin(false);
            user.setStatus(true);
            eruptDao.persist(user);
            return user;
        });
    }

}
