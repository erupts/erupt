package xyz.erupt.security.interceptor;

import jakarta.servlet.http.HttpServletRequest;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.HandlerMapping;
import xyz.erupt.annotation.Erupt;
import xyz.erupt.annotation.EruptField;
import xyz.erupt.annotation.sub_field.Edit;
import xyz.erupt.annotation.sub_field.EditType;
import xyz.erupt.core.annotation.EruptRouter;
import xyz.erupt.core.constant.EruptRestPath;
import xyz.erupt.core.context.MetaContext;
import xyz.erupt.core.module.MetaUserinfo;
import xyz.erupt.core.prop.EruptProp;
import xyz.erupt.core.service.EruptCoreService;
import xyz.erupt.upms.constant.EruptReqHeaderConst;
import xyz.erupt.upms.constant.SessionKey;
import xyz.erupt.upms.model.EruptMenu;
import xyz.erupt.upms.service.EruptSessionService;
import xyz.erupt.upms.service.EruptSiteSettingService;
import xyz.erupt.upms.service.EruptUserService;

import java.io.IOException;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * The headers only claim which erupt a request is about; what counts is the erupt the path serves.
 */
class ServedEruptTest {

    private static final String TOKEN = "token";

    private final EruptSecurityInterceptor interceptor = new EruptSecurityInterceptor();

    private final MockHttpServletResponse response = new MockHttpServletResponse();

    @Erupt(name = "open", authVerify = false)
    public static class OpenForm {
        @EruptField
        private Long id;
    }

    @Erupt(name = "child")
    public static class ChildModel {
        @EruptField
        private Long id;
    }

    @Erupt(name = "parent")
    public static class ParentModel {
        @EruptField
        private Long id;

        @EruptField(edit = @Edit(title = "child", type = EditType.REFERENCE_TABLE))
        private ChildModel child;
    }

    private static final List<Class<?>> MODELS = List.of(OpenForm.class, ChildModel.class, ParentModel.class);

    @BeforeEach
    void setUp() {
        MODELS.forEach(EruptCoreService::registerErupt);
        EruptSessionService sessions = mock(EruptSessionService.class);
        when(sessions.get(SessionKey.TOKEN_OLINE + TOKEN)).thenReturn(TOKEN);
        EruptUserService users = mock(EruptUserService.class);
        when(users.getSimpleUserInfo()).thenReturn(new MetaUserinfo());
        when(users.getEruptMenuByValue(any())).thenReturn(new EruptMenu());
        ReflectionTestUtils.setField(interceptor, "sessionService", sessions);
        ReflectionTestUtils.setField(interceptor, "eruptUserService", users);
        ReflectionTestUtils.setField(interceptor, "eruptSiteSettingService", mock(EruptSiteSettingService.class));
        ReflectionTestUtils.setField(interceptor, "eruptProp", new EruptProp());
    }

    @AfterEach
    void tearDown() {
        MODELS.forEach(it -> EruptCoreService.unregisterErupt(it.getSimpleName()));
        MetaContext.remove();
    }

    @Test
    void openEruptNeedsNoLogin() throws Exception {
        assertTrue(this.call(request(OpenForm.class, OpenForm.class, null, null)));
    }

    @Test
    void openEruptInTheHeaderOpensNoOther() throws Exception {
        assertFalse(this.call(request(ParentModel.class, OpenForm.class, null, null)));
        assertEquals(401, response.getStatus());
    }

    @Test
    void openEruptInTheHeaderGivesALoggedInUserNothingEither() throws Exception {
        assertFalse(this.call(request(ParentModel.class, OpenForm.class, null, TOKEN)));
        assertEquals(404, response.getStatus());
    }

    @Test
    void rightsAreThoseOfTheServedErupt() throws Exception {
        assertTrue(this.call(request(ParentModel.class, ChildModel.class, ParentModel.class, TOKEN)));
        assertEquals(ParentModel.class.getSimpleName(), MetaContext.getErupt().getName());
        assertTrue(this.call(request(ChildModel.class, ChildModel.class, ParentModel.class, TOKEN)));
        assertEquals(ChildModel.class.getSimpleName(), MetaContext.getErupt().getName());
    }

    private boolean call(HttpServletRequest request) throws IOException, NoSuchMethodException {
        return interceptor.preHandle(request, response, new HandlerMethod(this, ServedEruptTest.class.getDeclaredMethod("route")));
    }

    private static MockHttpServletRequest request(Class<?> path, Class<?> header, Class<?> parent, String token) {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setAttribute(HandlerMapping.URI_TEMPLATE_VARIABLES_ATTRIBUTE, Map.of(EruptRestPath.ERUPT_VAR, path.getSimpleName()));
        request.addHeader(EruptReqHeaderConst.ERUPT_HEADER_KEY, header.getSimpleName());
        if (null != parent) request.addHeader(EruptReqHeaderConst.ERUPT_PARENT_HEADER_KEY, parent.getSimpleName());
        if (null != token) request.addHeader(EruptReqHeaderConst.ERUPT_HEADER_TOKEN, token);
        return request;
    }

    @EruptRouter(verifyType = EruptRouter.VerifyType.ERUPT)
    public void route() {
    }

}
