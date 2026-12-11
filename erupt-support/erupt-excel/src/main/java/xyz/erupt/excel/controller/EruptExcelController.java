package xyz.erupt.excel.controller;

import xyz.erupt.core.exception.EruptApiErrorTip;
import xyz.erupt.core.util.EruptValueValidator;
import com.google.gson.JsonObject;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.transaction.Transactional;
import lombok.RequiredArgsConstructor;
import lombok.SneakyThrows;
import lombok.extern.slf4j.Slf4j;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;
import xyz.erupt.annotation.constant.SceneEnum;
import xyz.erupt.annotation.config.QueryExpression;
import xyz.erupt.annotation.fun.PowerObject;
import xyz.erupt.annotation.query.Condition;
import xyz.erupt.core.annotation.EruptRecordOperate;
import xyz.erupt.core.annotation.EruptRouter;
import xyz.erupt.core.constant.EruptRestPath;
import xyz.erupt.core.controller.EruptModifyController;
import xyz.erupt.core.exception.EruptWebApiRuntimeException;
import xyz.erupt.core.i18n.I18nTranslate;
import xyz.erupt.core.invoke.FieldPowerInvoke;
import xyz.erupt.core.invoke.DataProxyInvoke;
import xyz.erupt.core.naming.EruptRecordNaming;
import xyz.erupt.core.prop.EruptProp;
import xyz.erupt.core.service.EruptCoreService;
import xyz.erupt.core.service.EruptModifyService;
import xyz.erupt.core.service.EruptService;
import xyz.erupt.core.util.DateUtil;
import xyz.erupt.core.util.EruptUtil;
import xyz.erupt.core.util.Erupts;
import xyz.erupt.core.util.ReflectUtil;
import xyz.erupt.core.util.SecurityUtil;
import xyz.erupt.core.view.EruptModel;
import xyz.erupt.core.view.Page;
import xyz.erupt.core.view.R;
import xyz.erupt.core.view.TableQuery;
import xyz.erupt.excel.codec.TableCodec;
import xyz.erupt.excel.codec.TableCodecs;
import xyz.erupt.excel.codec.XlsxCodec;
import xyz.erupt.excel.service.EruptExcelService;
import xyz.erupt.excel.util.ExcelUtil;

import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.Date;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;

/**
 * Import and export
 *
 * @order 12
 * @apiNote Import and export in any registered TableCodec format.
 * The path keeps its historical "excel" segment and Excel stays the default, so a client that sends no format sees no change.
 *
 * @author YuePeng
 * date 10/15/18.
 */
@RestController
@RequestMapping(EruptRestPath.ERUPT_EXCEL)
@RequiredArgsConstructor
@Slf4j
public class EruptExcelController {

    private final EruptProp eruptProp;

    private final EruptExcelService excelService;

    private final TableCodecs codecs;

    private final XlsxCodec xlsxCodec;

    private final EruptModifyService eruptModifyService;

    private final EruptService eruptService;

    private final EruptModifyController eruptModifyController;

    /**
     * Export formats a client may offer.
     *
     * @return format code and display name of every registered codec
     */
    @GetMapping("/formats")
    @EruptRouter(authIndex = 1, verifyType = EruptRouter.VerifyType.LOGIN)
    public List<Map<String, Object>> formats() {
        return codecs.list().stream().map(it -> Map.<String, Object>of("format", it.format(), "name", it.name())).toList();
    }

    /**
     * Download the import template.
     *
     * @apiNote Always Excel: it carries the validations and hints a text format cannot. Needs import permission.
     * @param eruptName Simple class name of the @Erupt model
     * @download
     */
    @GetMapping(value = "/template/{erupt}")
    @EruptRouter(authIndex = 2, verifyType = EruptRouter.VerifyType.ERUPT, power = EruptRouter.Power.IMPORTABLE, resolve = EruptRouter.Resolve.EXCEL_TEMPLATE)
    // The template is always Excel: it carries the validations and hints a text format cannot
    public void template(@PathVariable("erupt") String eruptName,
                         HttpServletRequest request, HttpServletResponse response) throws IOException {
        if (eruptProp.isCsrfInspect() && SecurityUtil.csrfInspect(request, response)) return;
        EruptModel eruptModel = EruptCoreService.getErupt(eruptName);
        Erupts.powerLegal(eruptModel, PowerObject::isImportable);
        TableCodec codec = codecs.get(null);
        codec.write(excelService.template(eruptModel),
                ExcelUtil.downLoadFile(request, response, eruptModel.getErupt().name() + "_template." + codec.format()));
    }

    /**
     * Export rows.
     *
     * @apiNote Exports everything the query matches, or only the given ids. The format query parameter selects a codec from /formats and defaults to Excel. Needs export permission.
     * @param eruptName Simple class name of the @Erupt model
     * @param tableQuery Search conditions and sort
     * @param ids Primary keys to export instead of the whole query
     * @param format Codec format, default xlsx
     * @download
     */
    @PostMapping("/export/{erupt}")
    @EruptRecordOperate(value = "Export", dynamicConfig = EruptRecordNaming.class)
    @EruptRouter(authIndex = 2, verifyType = EruptRouter.VerifyType.ERUPT, power = EruptRouter.Power.EXPORT,
            payload = EruptRouter.Payload.TABLE_QUERY, resolve = EruptRouter.Resolve.EXCEL_EXPORT)
    public void export(@PathVariable("erupt") String eruptName,
                       @RequestBody TableQuery tableQuery,
                       @RequestParam(value = "ids", required = false) List<Object> ids,
                       @RequestParam(value = "format", required = false) String format,
                       HttpServletRequest request, HttpServletResponse response) throws IOException {
        if (eruptProp.isCsrfInspect() && SecurityUtil.csrfInspect(request, response)) return;
        EruptModel eruptModel = EruptCoreService.getErupt(eruptName);
        Erupts.powerLegal(eruptModel, PowerObject::isExport);
        TableCodec codec = codecs.get(format);
        tableQuery.setPageIndex(1);
        tableQuery.setPageSize(Page.PAGE_MAX_DATA);
        // the rows, their columns and their order are an export's: a field may be kept out of a file it shows on screen
        List<Condition> pkCondition = ids != null && !ids.isEmpty()
                ? List.of(new Condition(eruptModel.getErupt().primaryKeyCol(), ids, QueryExpression.IN)) : null;
        String fileName = eruptModel.getErupt().name() + "_" + DateUtil.getFormatDate(new Date(), DateUtil.ISO_8601) + "." + codec.format();
        codec.write(FieldPowerInvoke.export(() -> excelService.sheet(eruptModel, eruptService.getEruptData(eruptModel, tableQuery, pkCondition), tableQuery.getCondition())),
                ExcelUtil.downLoadFile(request, response, fileName));
    }

    /**
     * Import rows from an Excel file.
     *
     * @apiNote Multipart form field "file", in the layout of the template. Every row is validated and inserted through the normal add pipeline inside one transaction; the first failing row aborts the whole import. Needs import permission.
     * @param eruptName Simple class name of the @Erupt model
     * @param file Excel file
     * @return ok when every row was inserted
     */
    @PostMapping("/import/{erupt}")
    @EruptRecordOperate(value = "Import", dynamicConfig = EruptRecordNaming.class)
    @EruptRouter(authIndex = 2, verifyType = EruptRouter.VerifyType.ERUPT, power = EruptRouter.Power.IMPORTABLE, resolve = EruptRouter.Resolve.EXCEL_IMPORT)
    @Transactional
    public R<Void> importData(@PathVariable("erupt") String eruptName, @RequestParam("file") MultipartFile file) {
        EruptModel eruptModel = EruptCoreService.getErupt(eruptName);
        Erupts.powerLegal(eruptModel, PowerObject::isImportable, "Not import permission");
        if (file.isEmpty() || null == file.getOriginalFilename()) return R.errorDialog("No file");
        if (!xlsxCodec.accept(file.getOriginalFilename())) {
            throw new EruptWebApiRuntimeException(String.format(I18nTranslate.$translate("excel.unsupported_format"), file.getOriginalFilename()));
        }
        List<JsonObject> list;
        try (InputStream in = file.getInputStream()) {
            list = excelService.records(eruptModel, xlsxCodec.read(eruptModel, in));
        } catch (Exception e) {
            throw new EruptWebApiRuntimeException(String.format(I18nTranslate.$translate("excel.parse_error"), xlsxCodec.name(), e.getMessage()), e);
        }
        try {
            this.importRecords(eruptModel, list);
        } catch (Exception e) {
            log.error("import error {}", eruptModel.getEruptName(), e);
            throw new EruptWebApiRuntimeException(String.format(I18nTranslate.$translate("excel.import_error"), e.getMessage()));
        }
        return R.ok();
    }

    // Validate every record and insert them all; a record's row in the file is its index + 2
    @SneakyThrows
    @Transactional
    public void importRecords(EruptModel eruptModel, List<JsonObject> records) {
        List<Object> eruptDataList = new ArrayList<>();
        // an entity cannot hold the values of the fields added at runtime: they wait here for its key
        Map<Object, JsonObject> sources = new IdentityHashMap<>();
        int row = 1;
        for (JsonObject data : records) {
            row++;
            R<Void> validation = EruptUtil.validateEruptValue(eruptModel, data);
            if (!validation.isSuccess()) {
                throw new EruptWebApiRuntimeException(String.format(I18nTranslate.$translate("excel.row_error"), row, validation.getMessage()));
            }
            try {
                EruptValueValidator.validate(eruptModel, data, null);
            } catch (EruptApiErrorTip e) {
                throw new EruptWebApiRuntimeException(String.format(I18nTranslate.$translate("excel.row_error"), row, e.getMessage()));
            }
            Object entity = eruptModifyService.eruptInsertDataProcess(eruptModel, data);
            sources.put(entity, data);
            eruptDataList.add(entity);
        }
        DataProxyInvoke.invoke(eruptModel, (dataProxy -> dataProxy.excelImportProcess(eruptDataList)));
        eruptModifyController.batchAddEruptData(eruptModel, eruptDataList);
        if (!eruptModel.extended()) return;
        Field pk = ReflectUtil.findClassField(eruptModel.getClazz(), eruptModel.getErupt().primaryKeyCol());
        for (Object entity : eruptDataList) {
            JsonObject data = sources.get(entity);
            if (null != data) eruptModifyService.writeExtend(eruptModel, pk.get(entity), EruptUtil.extendValues(eruptModel, data, SceneEnum.ADD));
        }
    }

}
