package xyz.erupt.report.controller;

import freemarker.cache.StringTemplateLoader;
import freemarker.template.Configuration;
import freemarker.template.TemplateException;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.test.util.ReflectionTestUtils;

import java.io.StringWriter;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * An online template reads the data and the request; it creates no objects and reaches nothing else.
 */
class OnlineTemplateTest {

    @Test
    void dataAndRequestAreReadable() throws Exception {
        assertEquals("ann 1 7 /app", this.render("${data[0].name} ${data?size} ${request.getParameter('id')} ${request.contextPath}"));
    }

    @Test
    void nothingElseOfTheRequestIs() throws Exception {
        assertEquals("false false", this.render("${(request.servletContext??)?c} ${(request.session??)?c}"));
    }

    @Test
    void noObjectIsCreated() {
        assertThrows(TemplateException.class, () -> this.render("<#assign it='freemarker.template.utility.StandardCompress'?new()>"));
    }

    private String render(String template) throws Exception {
        EruptReportTplController controller = new EruptReportTplController();
        controller.post();
        Configuration freemarker = (Configuration) ReflectionTestUtils.getField(controller, "freemarker");
        ((StringTemplateLoader) freemarker.getTemplateLoader()).putTemplate("chart", template);
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setContextPath("/app");
        request.addParameter("id", "7");
        StringWriter writer = new StringWriter();
        freemarker.getTemplate("chart").process(Map.of("data", List.of(Map.of("name", "ann")), "request", request), writer);
        return writer.toString();
    }

}
