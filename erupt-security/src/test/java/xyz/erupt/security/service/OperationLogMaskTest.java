package xyz.erupt.security.service;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.servlet.HandlerMapping;
import xyz.erupt.annotation.Erupt;
import xyz.erupt.annotation.EruptField;
import xyz.erupt.annotation.sub_erupt.RowOperation;
import xyz.erupt.annotation.sub_field.Edit;
import xyz.erupt.annotation.sub_field.EditType;
import xyz.erupt.core.constant.EruptRestPath;
import xyz.erupt.core.service.EruptCoreService;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * No secret of a request reaches the operation log, whichever shape the request has; the rest stays readable.
 */
class OperationLogMaskTest {

    private static final String HIDDEN = "hide-me";

    private final MockHttpServletRequest request = new MockHttpServletRequest();

    private final OperationService service = new OperationService();

    // neither name tells it holds a secret: the component does
    @Erupt(name = "row")
    public static class SecretRow {
        @EruptField
        private Long id;

        @EruptField(edit = @Edit(title = "code", type = EditType.PASSWORD))
        private String code;
    }

    @Erupt(name = "account", rowOperation = @RowOperation(code = "reset", title = "reset", eruptClass = SecretRow.class))
    public static class SecretHost {
        @EruptField
        private Long id;

        @EruptField(edit = @Edit(title = "name"))
        private String name;

        @EruptField(edit = @Edit(title = "pin", type = EditType.PASSWORD))
        private String pin;

        @EruptField(edit = @Edit(title = "row", type = EditType.COMBINE))
        private SecretRow row;
    }

    private static final List<Class<?>> MODELS = List.of(SecretRow.class, SecretHost.class);

    @BeforeEach
    void setUp() {
        MODELS.forEach(EruptCoreService::registerErupt);
        ReflectionTestUtils.setField(service, "request", request);
        request.setAttribute(HandlerMapping.URI_TEMPLATE_VARIABLES_ATTRIBUTE,
                Map.of(EruptRestPath.ERUPT_VAR, SecretHost.class.getSimpleName(), "code", "reset"));
    }

    @AfterEach
    void tearDown() {
        MODELS.forEach(it -> EruptCoreService.unregisterErupt(it.getSimpleName()));
    }

    @Test
    void passwordFieldsAreMaskedAtEveryDepth() {
        assertMasked("{'name':'ann','pin':'hide-me','row':{'id':1,'code':'hide-me'}}", "ann");
        assertMasked("[{'name':'ann','pin':'hide-me'}]", "ann");
        assertMasked("{'ids':['7'],'param':{'code':'hide-me'}}", "7");
    }

    @Test
    void secretsInPlainTextFieldsGoByTheirName() {
        assertMasked("{'name':'app','appid':'es1','secret':'hide-me','clientSecret':'hide-me','passwordA':'hide-me','apiKey':'hide-me'}", "es1");
    }

    @Test
    void aValueNamedBesideItIsMasked() {
        assertMasked("{'id':'1','field':'pin','value':'hide-me'}", "pin");
        assertMasked("{'ids':['1'],'field':'secret','value':'hide-me'}", "secret");
        assertMasked("{'key':'mail.host','type':'PASSWORD','value':'hide-me'}", "mail.host");
        assertMasked("{'key':'mail.host','secret':true,'value':'hide-me'}", "mail.host");
        assertMasked("{'key':'mail.password','type':'STRING','value':'hide-me'}", "mail.password");
    }

    @Test
    void everythingElseStaysReadable() {
        String body = "{\"field\":\"name\",\"value\":\"ann\",\"maxToken\":100,\"secret\":false,\"pin\":null}";
        assertEquals(body, this.masked(body));
        assertNull(this.masked(null));
    }

    @Test
    void bodyThatCannotBeReadIsNotRecorded() {
        assertFalse(this.masked("{'pin':'hide-me'").contains(HIDDEN));
    }

    @Test
    void requestParametersAreMaskedToo() {
        request.addParameter("_token", HIDDEN);
        request.addParameter("page", "3");
        String params = ReflectionTestUtils.invokeMethod(service, "findRequestParamVal", request);
        assertFalse(params.contains(HIDDEN), params);
        assertTrue(params.contains("page=[3]"), params);
    }

    private void assertMasked(String body, String kept) {
        String masked = this.masked(body.replace('\'', '"'));
        assertFalse(masked.contains(HIDDEN), masked);
        assertTrue(masked.contains(kept), masked);
    }

    private String masked(String body) {
        return ReflectionTestUtils.invokeMethod(service, "masked", body);
    }

}
