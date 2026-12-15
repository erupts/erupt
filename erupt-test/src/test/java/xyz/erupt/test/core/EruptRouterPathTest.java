package xyz.erupt.test.core;

import jakarta.annotation.Resource;
import org.junit.jupiter.api.Test;
import org.springframework.context.ApplicationContext;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;
import xyz.erupt.core.annotation.EruptRouter;
import xyz.erupt.core.constant.EruptRestPath;
import xyz.erupt.test.EruptApplicationTests;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * What an {@link EruptRouter} route is authorized against comes from the route itself: the {erupt} path
 * variable of an ERUPT route, the verifyHandler of a MENU route.
 */
public class EruptRouterPathTest extends EruptApplicationTests {

    @Resource
    private ApplicationContext applicationContext;

    // Every ERUPT route names its erupt, every MENU route its verifyHandler
    @Test
    void shippedRoutesNameWhatTheyAreCheckedAgainst() {
        List<String> seen = new ArrayList<>();
        applicationContext.getBeansOfType(RequestMappingHandlerMapping.class).values().forEach(mapping ->
                mapping.getHandlerMethods().forEach((info, method) -> {
                    EruptRouter router = method.getMethodAnnotation(EruptRouter.class);
                    if (null == router || !method.getBeanType().getName().startsWith("xyz.erupt")) return;
                    seen.add(method.toString());
                    if (router.verifyType() == EruptRouter.VerifyType.MENU) {
                        assertFalse(router.verifyHandler().isInterface(), method + " has no verifyHandler");
                    }
                    if (router.verifyType() == EruptRouter.VerifyType.ERUPT) {
                        info.getPatternValues().forEach(pattern -> assertTrue(
                                pattern.contains(EruptRestPath.ERUPT_NAME_HOLDER), pattern + " has no {erupt}"));
                    }
                }));
        assertTrue(seen.size() > 100, "the erupt routes were not found: " + seen.size());
    }

}
