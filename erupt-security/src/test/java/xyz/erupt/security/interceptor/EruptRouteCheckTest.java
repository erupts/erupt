package xyz.erupt.security.interceptor;

import org.junit.jupiter.api.Test;
import org.springframework.context.event.ContextRefreshedEvent;
import org.springframework.context.support.StaticApplicationContext;
import org.springframework.web.servlet.mvc.method.RequestMappingInfo;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;
import xyz.erupt.core.annotation.EruptRouter;

import static org.junit.jupiter.api.Assertions.*;

/**
 * An ERUPT route is authorized against the erupt its path names and a MENU route against its verifyHandler;
 * one that lacks it is refused at startup.
 */
class EruptRouteCheckTest {

    private final EruptSecurityInterceptor interceptor = new EruptSecurityInterceptor();

    @Test
    void eruptRouteWithoutEruptVariableStopsStartup() {
        assertDoesNotThrow(() -> interceptor.checkRoutes(routes("/erupt-api/demo/{erupt}/list", "named")));
        // a variable of another name does not name the erupt
        assertThrows(IllegalStateException.class, () -> interceptor.checkRoutes(routes("/erupt-api/{model}/list", "named")));
        IllegalStateException e = assertThrows(IllegalStateException.class,
                () -> interceptor.checkRoutes(routes("/erupt-api/demo/list", "named")));
        assertTrue(e.getMessage().contains("/erupt-api/demo/list"), e.getMessage());
        // only ERUPT routes are held to it
        assertDoesNotThrow(() -> interceptor.checkRoutes(routes("/erupt-api/demo/list", "login")));
    }

    @Test
    void menuRouteWithoutVerifyHandlerStopsStartup() {
        assertThrows(IllegalStateException.class, () -> interceptor.checkRoutes(routes("/erupt-api/demo/page", "menu")));
    }

    private ContextRefreshedEvent routes(String path, String method) throws NoSuchMethodException {
        RequestMappingHandlerMapping mapping = new RequestMappingHandlerMapping();
        mapping.registerMapping(RequestMappingInfo.paths(path).build(), this, EruptRouteCheckTest.class.getDeclaredMethod(method));
        StaticApplicationContext context = new StaticApplicationContext();
        context.getBeanFactory().registerSingleton("mapping", mapping);
        context.refresh();
        return new ContextRefreshedEvent(context);
    }

    @EruptRouter(verifyType = EruptRouter.VerifyType.ERUPT)
    void named() {
    }

    @EruptRouter(verifyType = EruptRouter.VerifyType.LOGIN)
    void login() {
    }

    @EruptRouter(verifyType = EruptRouter.VerifyType.MENU)
    void menu() {
    }

}
