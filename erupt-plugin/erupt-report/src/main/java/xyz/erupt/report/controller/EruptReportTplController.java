package xyz.erupt.report.controller;

import com.google.gson.Gson;
import com.google.gson.reflect.TypeToken;
import freemarker.cache.StringTemplateLoader;
import freemarker.ext.beans.WhitelistMemberAccessPolicy;
import freemarker.template.Configuration;
import freemarker.template.DefaultObjectWrapperBuilder;
import freemarker.template.TemplateException;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.Resource;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.SneakyThrows;
import org.springframework.web.bind.annotation.*;
import xyz.erupt.annotation.sub_erupt.Tpl;
import xyz.erupt.core.annotation.EruptRouter;
import xyz.erupt.core.config.GsonFactory;
import xyz.erupt.core.exception.EruptWebApiRuntimeException;
import xyz.erupt.report.constant.ReportConst;
import xyz.erupt.report.model.BiChart;
import xyz.erupt.report.model.BiTpl;
import xyz.erupt.report.service.ReportService;
import xyz.erupt.tpl.engine.FreemarkerEngine;
import xyz.erupt.tpl.service.EruptTplService;

import java.io.IOException;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * @author YuePeng
 * date 2022/1/1 23:46
 */
@RestController
@RequestMapping(ReportConst.BATH_PATH)
public class EruptReportTplController {

    @Resource
    private ReportService biService;

    @Resource
    private EruptTplService eruptTplService;

    @PersistenceContext
    private EntityManager entityManager;

    private final Gson gson = GsonFactory.getGson();

    private final Configuration freemarker = new FreemarkerEngine().init();

    private static final String HTML = "<!DOCTYPE html>\n" +
            "<html lang=\"en\">\n" +
            "<head>\n" +
            "    <meta charset=\"UTF-8\">\n" +
            "    <title></title>\n" +
            "</head>\n" +
            "<body>\n" +
            ReportConst.SIMPLE_PLACEHOLDER +
            "</body>\n" +
            "</html>";

    // what an online template may call; anything else of an object reads as missing
    private static final List<String> TEMPLATE_MEMBERS = List.of(
            "java.lang.Object.toString()",
            "jakarta.servlet.ServletRequest.getParameter(java.lang.String)",
            "jakarta.servlet.ServletRequest.getParameterValues(java.lang.String)",
            "jakarta.servlet.ServletRequest.getParameterMap()",
            "jakarta.servlet.http.HttpServletRequest.getContextPath()",
            "jakarta.servlet.http.HttpServletRequest.getRequestURI()",
            "jakarta.servlet.http.HttpServletRequest.getMethod()");

    @PostConstruct
    @SneakyThrows
    public void post() {
        freemarker.setTemplateLoader(new StringTemplateLoader());
        // An online template is typed in by a user: of the objects it is handed it may read the request, and nothing
        // that leads from there to the application context
        DefaultObjectWrapperBuilder wrapper = new DefaultObjectWrapperBuilder(freemarker.getIncompatibleImprovements());
        wrapper.setMemberAccessPolicy(new WhitelistMemberAccessPolicy(WhitelistMemberAccessPolicy.MemberSelector
                .parse(TEMPLATE_MEMBERS, false, EruptReportTplController.class.getClassLoader())));
        freemarker.setObjectWrapper(wrapper.build());
    }

    @GetMapping(value = "/{code}/custom-chart/{id}", produces = {"text/html;charset=UTF-8"})
    @EruptRouter(verifyType = EruptRouter.VerifyType.MENU, verifyHandler = EruptReportController.class, verifyMethod = EruptRouter.VerifyMethod.PARAM)
    public void customerChart(@PathVariable("code") String code,
                              @PathVariable("id") Long chartId,
                              @RequestParam("condition") String conditionStr,
                              HttpServletRequest request,
                              HttpServletResponse response) throws IOException, TemplateException {
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        Map<String, Object> condition = gson.fromJson(URLDecoder.decode(conditionStr,
                StandardCharsets.UTF_8), new TypeToken<Map<String, Object>>() {
        }.getType());
        BiChart biChart = entityManager.find(BiChart.class, chartId);
        biService.verifyBiMenuPermissions(biChart.getBi(), code);
        if (null == biChart.getBiTpl()) throw new EruptWebApiRuntimeException("Tpl not config");
        Map<String, Object> map = new HashMap<>();
        String data = "data";
        map.put(data, biService.startQuery(biChart.getName(),biChart.getSqlStatement(), biChart.getCacheTime(), biChart.getClassHandler(), biChart.getDataSource(), condition));
        map.put("dataJson", gson.toJson(map.get(data)));
        if (BiTpl.TYPE_ONLINE.equals(biChart.getBiTpl().getType())) {
            map.put("request", request);
            StringTemplateLoader stringTemplateLoader = (StringTemplateLoader) freemarker.getTemplateLoader();
            stringTemplateLoader.putTemplate(biChart.getCode(), HTML.replace(ReportConst.SIMPLE_PLACEHOLDER, biChart.getBiTpl().getTpl()));
            freemarker.getTemplate(biChart.getCode(), "utf-8").process(map, response.getWriter());
        } else if (BiTpl.TYPE_PATH.equals(biChart.getBiTpl().getType())) {
            eruptTplService.tplRender(Tpl.Engine.FreeMarker, biChart.getBiTpl().getPath(), map, response.getWriter());
        }

    }

}
