package xyz.erupt.test.upms;

import com.google.gson.JsonObject;
import jakarta.annotation.Resource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import xyz.erupt.core.context.MetaContext;
import xyz.erupt.core.context.MetaErupt;
import xyz.erupt.core.controller.EruptComponentController;
import xyz.erupt.core.exception.EruptWebApiRuntimeException;
import xyz.erupt.core.module.MetaMenu;
import xyz.erupt.core.module.MetaUserinfo;
import xyz.erupt.core.service.EruptCoreService;
import xyz.erupt.core.util.Erupts;
import xyz.erupt.job.model.EruptJob;
import xyz.erupt.linq.lambda.LambdaSee;
import xyz.erupt.test.EruptApplicationTests;
import xyz.erupt.test.upms.model.ButtonForm;
import xyz.erupt.test.upms.model.ButtonHost;
import xyz.erupt.test.upms.model.ButtonScope;
import xyz.erupt.upms.enums.EruptFunPermissions;
import xyz.erupt.upms.model.EruptMenu;
import xyz.erupt.upms.model.EruptOpenApi;
import xyz.erupt.upms.model.data_proxy.EruptOpenApiDataProxy;
import xyz.erupt.upms.service.EruptTokenService;
import xyz.erupt.upms.util.UPMSUtil;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Who may run what a form or a row offers: a BUTTON field runs for whoever may fill in its form, and
 * replacing an Open API secret is a permission of its own. Holding the menu alone is enough for neither.
 */
class ButtonPowerTest extends EruptApplicationTests {

    private static final String JOB = EruptJob.class.getSimpleName();

    private static final String HOST = ButtonHost.class.getSimpleName();

    @Resource
    private EruptComponentController controller;

    @Resource
    private EruptTokenService eruptTokenService;

    private String token;

    @AfterEach
    void logout() {
        if (null != token) eruptTokenService.logoutToken("button-power", token);
        MetaContext.remove();
    }

    @Test
    void viewOnlyUserCannotPressAFormButton() {
        this.login(JOB);
        assertRefused(JOB, null);
    }

    @Test
    void addOrEditIsEnoughForAFormButton() {
        this.login(JOB, right(JOB, EruptFunPermissions.ADD));
        assertNotNull(this.press(JOB, null));
        this.login(JOB, right(JOB, EruptFunPermissions.EDIT));
        assertNotNull(this.press(JOB, null));
    }

    @Test
    void rowOperationFormFollowsItsHost() {
        this.login(HOST);
        assertEquals("ran", this.press(ButtonForm.class.getSimpleName(), HOST), "the operation is open to the user, so is its form");
    }

    @Test
    void aNodeIsSentTheHostWithItsPrefix() {
        this.login(HOST);
        assertEquals("ran", this.press(ButtonForm.class.getSimpleName(), "node." + HOST));
    }

    @Test
    void scopeFormIsOpenToWhoeverSeesTheHost() {
        this.login(HOST);
        assertEquals("ran", this.press(ButtonScope.class.getSimpleName(), HOST));
        assertRefused(ButtonScope.class.getSimpleName(), null);
    }

    @Test
    void referredModelKeepsItsOwnRights() {
        this.login(HOST, right(HOST, EruptFunPermissions.EDIT));
        assertRefused(JOB, HOST);
        this.login(HOST, JOB, right(JOB, EruptFunPermissions.EDIT));
        assertNotNull(this.press(JOB, HOST));
    }

    @Test
    void openApiSecretNeedsItsOwnPermission() {
        assertTrue(eruptDao.lambdaQuery(EruptMenu.class).eq(EruptMenu::getCode, EruptOpenApi.UPDATE_SECRET_PERMISSION).exists(),
                "the permission is seeded, so a role can be given it");
        this.login(EruptOpenApi.class.getSimpleName());
        assertFalse(this.secretOperationShown());
        this.login(EruptOpenApi.class.getSimpleName(), EruptOpenApi.UPDATE_SECRET_PERMISSION);
        assertTrue(this.secretOperationShown());
    }

    // the operations of a model are those its show expression leaves to the user, for the page and the endpoint alike
    private boolean secretOperationShown() {
        return Arrays.stream(EruptCoreService.getErupt(EruptOpenApi.class.getSimpleName()).getErupt().rowOperation())
                .anyMatch(it -> EruptOpenApiDataProxy.class == it.operationHandler());
    }

    private void assertRefused(String erupt, String parent) {
        assertThrows(EruptWebApiRuntimeException.class, () -> this.press(erupt, parent));
    }

    private String press(String erupt, String parent) {
        MetaContext.register(new MetaErupt(erupt, erupt));
        JsonObject form = new JsonObject();
        form.addProperty(LambdaSee.field(EruptJob::getCron), "0 0 0 * * ?");
        String field = JOB.equals(erupt) ? LambdaSee.field(EruptJob::getValidateCron) : LambdaSee.field(ButtonForm::getRun);
        String eval = controller.buttonClick(erupt, field, form, parent).getData().getEval();
        assertEquals(erupt, MetaContext.getErupt().getName(), "the context is left as it was");
        return eval;
    }

    private static String right(String erupt, EruptFunPermissions permission) {
        return UPMSUtil.getEruptFunPermissionsCode(erupt, permission);
    }

    private void login(String... menuValues) {
        MetaUserinfo user = new MetaUserinfo();
        user.setId(-1L);
        user.setAccount("button-power");
        user.setUsername("button-power");
        token = Erupts.generateCode(22);
        List<MetaMenu> menus = new ArrayList<>();
        for (String value : menuValues) menus.add(MetaMenu.createSimpleMenu(value, value, value, null, 1, "button"));
        eruptTokenService.loginToken(user, menus, token, 5);
        MetaContext.registerToken(token);
    }

}
