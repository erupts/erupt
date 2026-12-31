package xyz.erupt.ai_claw.tool;

import com.google.gson.JsonElement;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.langchain4j.agent.tool.P;
import dev.langchain4j.agent.tool.Tool;
import jakarta.annotation.Resource;
import org.apache.commons.lang3.StringUtils;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;
import xyz.erupt.annotation.ai.AiConfirm;
import xyz.erupt.annotation.ai.AiToolbox;
import xyz.erupt.annotation.fun.FieldPowerHandler;
import xyz.erupt.annotation.fun.PowerObject;
import xyz.erupt.annotation.query.Condition;
import xyz.erupt.annotation.query.Sort;
import xyz.erupt.annotation.sub_erupt.RowOperation;
import xyz.erupt.annotation.sub_field.Edit;
import xyz.erupt.ai_claw.service.ModelChangePreview;
import xyz.erupt.core.ai.AiChange;
import xyz.erupt.core.ai.AiChangePreview;
import xyz.erupt.core.config.GsonFactory;
import xyz.erupt.core.context.MetaContext;
import xyz.erupt.core.context.MetaErupt;
import xyz.erupt.core.controller.EruptDataController;
import xyz.erupt.core.exception.EruptApiErrorTip;
import xyz.erupt.core.exception.EruptWebApiRuntimeException;
import xyz.erupt.core.i18n.I18nTranslate;
import xyz.erupt.core.invoke.ExprInvoke;
import xyz.erupt.core.invoke.EruptRemoteRouterManager;
import xyz.erupt.core.module.EruptModuleInvoke;
import xyz.erupt.core.module.MetaUserinfo;
import xyz.erupt.core.scope.EruptScopeService;
import xyz.erupt.core.service.EruptCoreService;
import xyz.erupt.core.service.EruptModifyService;
import xyz.erupt.core.service.EruptService;
import xyz.erupt.core.util.EruptUtil;
import xyz.erupt.core.util.EruptValueValidator;
import xyz.erupt.core.util.Erupts;
import xyz.erupt.core.view.EruptFieldModel;
import xyz.erupt.core.view.EruptModel;
import xyz.erupt.core.view.Page;
import xyz.erupt.core.view.R;
import xyz.erupt.core.view.TableQuery;
import xyz.erupt.upms.service.EruptUserService;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * @author YuePeng
 * date 2026/4/6 23:25
 */
@AiToolbox
@Component
@ConditionalOnProperty(name = "erupt.ai.claw.enabled", havingValue = "true")
public class EruptModelTools implements AiChangePreview {

    @Resource
    private EruptService eruptService;

    @Resource
    private EruptDataController eruptDataController;

    @Resource
    private EruptModifyService eruptModifyService;

    @Resource
    private EruptUserService eruptUserService;

    @Resource
    private ModelChangePreview modelChangePreview;

    @Resource
    private TransactionTemplate transactionTemplate;

    @Resource
    private EruptScopeService eruptScopeService;

    // the user is asked once a call
    private static final String BATCH_HINT = "Pass all records in one call, never one call per record: if one is refused, none is saved. Dates are yyyy-MM-dd, or yyyy-MM-ddTHH:mm:ss with a time.";

    private static final int DEFAULT_PAGE_SIZE = 20;

    private static final int MAX_PAGE_SIZE = 200;

    // keys of the body the operation route reads
    private static final String OPERATION_IDS = "ids";

    private static final String OPERATION_PARAM = "param";

    public static final String ERUPT_NAME_PARAM_HINT = "Erupt model name (call eruptModelList first if unknown)";

    @Tool("List all loaded Erupt modules with their name and description. " +
            "Use this to understand what features and capabilities are available in the current deployment.")
    public String getEruptModules() {
        List<String> modules = new ArrayList<>();
        EruptModuleInvoke.invoke(m -> {
            var info = m.info();
            modules.add(info.getName() + (info.getDescription() != null ? ": " + info.getDescription() : ""));
        });
        return modules.isEmpty() ? "No modules loaded." : String.join("\n", modules);
    }

    @Tool("Erupt data model list")
    public String eruptModelList() {
        String token = requireToken();
        // a tenant's administrator lists what its package's menus offer, not every model of the deployment
        boolean superAdmin = requireLogin(token).isPlatformAdmin();
        // One Redis round trip: read all allowed menu values up front, then match in-memory.
        // Menu keys are stored lower-cased (see EruptTokenService#loginToken).
        Map<String, Boolean> allowedMenus = superAdmin ? null : eruptUserService.getEruptMenuValuesMap(token);
        StringBuilder sb = new StringBuilder();
        for (EruptModel erupt : EruptCoreService.getErupts()) {
            if (!erupt.getErupt().power().ai()) continue;
            if (superAdmin || allowedMenus.containsKey(erupt.getEruptName().toLowerCase())) {
                sb.append(erupt.getEruptName()).append(": ").append(erupt.getErupt().name()).append("\n");
            }
        }
        // erupt-cloud: include erupts served by remote nodes (call eruptSchema to inspect their fields).
        // Remote erupts have no local annotation — access-control gating is deferred to the owning node.
        if (null != EruptRemoteRouterManager.get()) {
            for (String name : EruptRemoteRouterManager.get().remoteEruptNames()) {
                if (superAdmin || allowedMenus.containsKey(name.toLowerCase())) {
                    sb.append(name).append("\n");
                }
            }
        }
        return sb.toString();
    }

    @Tool("Erupt data model schema. If the erupt model name is not specified, call eruptModelList first to get available model names.")
    public String eruptSchema(@P(ERUPT_NAME_PARAM_HINT) String eruptName) {
        checkErupt(eruptName, PowerObject::isQuery);
        EruptModel erupt = EruptCoreService.getEruptView(eruptName);
        return GsonFactory.getGson().toJson(erupt);
    }

    @Tool("Query erupt model data with structured filter conditions, sort and pagination. " +
            "Call eruptSchema first to discover field names. Returns a Page with pageIndex/pageSize/total/list.")
    public String eruptDataQuery(
            @P(ERUPT_NAME_PARAM_HINT) String eruptName,
            @P("Filter conditions. Each Condition has: key (field name), expression (EQ/NEQ/GT/GTE/LT/LTE/LIKE/NOT_LIKE/IN/NOT_IN/RANGE/NULL/NOT_NULL), value (filter value; array for IN/NOT_IN/RANGE). Null or empty for no filter.")
            List<Condition> conditions,
            @P("Sort orders. Each Sort has: field (field name), direction (ASC/DESC). Null or empty for default order.")
            List<Sort> sort,
            @P("Page index, 1-based. Defaults to 1.") Integer pageIndex,
            @P("Page size, defaults to 20, max 200.") Integer pageSize) {
        checkErupt(eruptName, PowerObject::isQuery);
        TableQuery tableQuery = new TableQuery();
        tableQuery.setPageIndex(null == pageIndex || pageIndex < 1 ? 1 : pageIndex);
        tableQuery.setPageSize(null == pageSize || pageSize < 1
                ? DEFAULT_PAGE_SIZE : Math.min(pageSize, MAX_PAGE_SIZE));
        tableQuery.setCondition(null == conditions ? new ArrayList<>() : conditions);
        tableQuery.setSort(sort);
        EruptModel eruptModel = EruptCoreService.getEruptWithRemote(eruptName);
        // the list query drops a condition or a sort it cannot apply, and the rows would read as filtered or ordered
        // (a remote model is filtered by its own node, whose fields are not known here)
        if (!eruptModel.isRemote()) {
            List<String> ignored = tableQuery.getCondition().stream().map(Condition::getKey)
                    .filter(key -> !EruptUtil.searchable(eruptModel.getEruptFieldMap().get(key))).toList();
            if (!ignored.isEmpty()) {
                throw new EruptWebApiRuntimeException("Cannot filter " + eruptName + " by " + ignored + ". Searchable fields: "
                        + eruptModel.getEruptFieldModels().stream().filter(EruptUtil::searchable).map(EruptFieldModel::getFieldName).toList());
            }
            List<String> unsorted = Optional.ofNullable(sort).orElse(List.of()).stream().map(Sort::getField)
                    .filter(field -> !EruptUtil.sortable(eruptModel, field)).toList();
            if (!unsorted.isEmpty()) {
                throw new EruptWebApiRuntimeException("Cannot sort " + eruptName + " by " + unsorted + ". Sortable fields: "
                        + eruptModel.getEruptFieldModels().stream().map(EruptFieldModel::getFieldName).filter(field -> EruptUtil.sortable(eruptModel, field)).toList());
            }
        }
        Page result = eruptService.getEruptData(eruptModel, tableQuery, null);
        return GsonFactory.getGson().toJson(result);
    }

    @Tool("Insert one or more new records into the specified erupt model. Call eruptSchema first to ensure each record contains all required fields with correct types. " + BATCH_HINT)
    @AiConfirm(AiConfirm.Action.ADD)
    public String insertEruptData(
            @P(ERUPT_NAME_PARAM_HINT) String eruptName,
            @P("The new record as a JSON object text, e.g. {\"code\":\"HQ\",\"name\":\"Headquarters\"}. Field names and types must match the model schema obtained from eruptSchema. For several records, a JSON array of such objects.") String data) {
        checkErupt(eruptName, PowerObject::isAdd);
        EruptModel model = EruptCoreService.getEruptWithRemote(eruptName);
        return "Insert success, Primary key:" + this.writeAll(data, it -> eruptModifyService.insertEruptData(model, it)).stream().map(String::valueOf).collect(Collectors.joining(", "));
    }

    @Tool("Fetch a single erupt model record by its primary key ID.")
    public String findEruptDataByPk(
            @P(ERUPT_NAME_PARAM_HINT) String eruptName,
            @P("Primary key value of the record to retrieve") String id) {
        checkErupt(eruptName, PowerObject::isQuery);
        return GsonFactory.getGson().toJson(eruptDataController.getEruptDataById(eruptName, id));
    }


    @Tool("Update one or more existing records in the specified erupt model. It is strongly recommended to retrieve the current records first (findEruptDataByPk), then modify only the necessary fields before submitting the update. Each record must include the primary key field. " + BATCH_HINT)
    @AiConfirm(AiConfirm.Action.EDIT)
    public String updateEruptData(
            @P(ERUPT_NAME_PARAM_HINT) String eruptName,
            @P("The updated record as a JSON object text. Must include the primary key field. Obtain the full record via findEruptDataByPk first to avoid overwriting fields with null or incorrect values. For several records, a JSON array of such objects.") String data) {
        checkErupt(eruptName, PowerObject::isEdit);
        EruptModel model = EruptCoreService.getEruptWithRemote(eruptName);
        this.writeAll(data, it -> {
            eruptModifyService.updateEruptData(model, it);
            return null;
        });
        return "success";
    }

    @Tool("Delete one or more records from the specified erupt model by their primary key IDs.")
    @AiConfirm(AiConfirm.Action.DELETE)
    public String deleteEruptData(
            @P(ERUPT_NAME_PARAM_HINT) String eruptName,
            @P("List of primary key values identifying the records to delete. Use findEruptDataByPk or eruptDataQuery to confirm IDs before deletion.") List<Object> ids) {
        checkErupt(eruptName, PowerObject::isDelete);
        eruptModifyService.deleteEruptData(EruptCoreService.getEruptWithRemote(eruptName), ids, false);
        return "success";
    }

    @Tool("List the row operations of an erupt model: its business actions, such as approve or ship, which plain " +
            "insert/update/delete cannot perform. Each has a code, a mode (SINGLE: exactly one row, MULTI and MULTI_ONLY: " +
            "one or more rows, BUTTON: no row), an optional condition a row must meet (ifExpr, JavaScript over `item`), " +
            "an optional confirmation prompt and the fields of the form it asks for.")
    public String eruptOperations(@P(ERUPT_NAME_PARAM_HINT) String eruptName) {
        return GsonFactory.getGson().toJson(Arrays.stream(this.operable(eruptName).getErupt().rowOperation())
                .filter(EruptModelTools::callable).map(Operation::of).toList());
    }

    @Tool("Run a row operation of an erupt model. This performs a real business action: call eruptOperations first, " +
            "pass the rows its mode asks for, check its ifExpr against each row, and when it carries a confirmation " +
            "prompt ask the user before running it.")
    @AiConfirm(AiConfirm.Action.OPERATE)
    public String invokeEruptOperation(
            @P(ERUPT_NAME_PARAM_HINT) String eruptName,
            @P("Operation code, from eruptOperations") String code,
            @P(value = "Primary keys of the rows to act on; omit for a BUTTON operation", required = false) List<String> ids,
            @P(value = "Form values as a JSON object text, for an operation that asks for a form", required = false) String form) {
        RowOperation operation = this.operation(eruptName, code);
        int rows = null == ids ? 0 : ids.size();
        // the route answers success without running anything when a row operation is sent no row
        Erupts.requireTrue(switch (operation.mode()) {
            case BUTTON -> true;
            case SINGLE -> rows == 1;
            case MULTI, MULTI_ONLY -> rows >= 1;
        }, "Operation " + code + " is " + operation.mode() + ", it was given " + rows + " row(s)");
        JsonObject body = new JsonObject();
        body.add(OPERATION_IDS, GsonFactory.getGson().toJsonTree(operation.mode() == RowOperation.Mode.BUTTON || null == ids ? List.of() : ids));
        body.add(OPERATION_PARAM, void.class == operation.eruptClass() ? JsonNull.INSTANCE
                : null == form || form.isBlank() ? new JsonObject() : JsonParser.parseString(form));
        R<?> result = eruptDataController.eruptOperatorExec(eruptName, code, body);
        Erupts.requireTrue(result.isSuccess(), result.getMessage());
        return StringUtils.defaultIfBlank(result.getMessage(), "success");
    }

    // an object, or an array of them
    private static List<JsonObject> records(String data) {
        JsonElement json = JsonParser.parseString(data);
        List<JsonObject> records = json.isJsonArray() ? json.getAsJsonArray().asList().stream().map(JsonElement::getAsJsonObject).toList() : List.of(json.getAsJsonObject());
        Erupts.requireFalse(records.isEmpty(), "No record was given");
        return records;
    }

    // shortcut: all or none holds for what the transaction covers; the records of a cloud node or of another
    // data source written before the one that fails stay, until those can be written in one call
    private List<Object> writeAll(String data, Function<JsonObject, Object> write) {
        return transactionTemplate.execute(status -> each(data, write));
    }

    private static <T> List<T> each(String data, Function<JsonObject, T> action) {
        List<JsonObject> records = records(data);
        List<T> done = new ArrayList<>();
        for (JsonObject record : records) {
            try {
                done.add(action.apply(record));
            } catch (RuntimeException e) {
                if (records.size() == 1) throw e;
                throw new EruptWebApiRuntimeException("Record " + (done.size() + 1) + " of " + records.size() + ": " + e.getMessage());
            }
        }
        return done;
    }

    // what the save would refuse is for the model to put right: the user is not asked about it
    private JsonObject valid(EruptModel model, JsonObject record, FieldPowerHandler.Scene scene) {
        if (model.isRemote()) return record;
        JsonObject data = record.deepCopy();
        eruptScopeService.bind(model, data);
        R<Void> validation = EruptUtil.validateEruptValue(model, data, scene);
        if (!validation.isSuccess()) throw new EruptApiErrorTip(validation);
        // a value an edit leaves as it was passes unchecked: only the save knows which
        if (FieldPowerHandler.Scene.ADD == scene) EruptValueValidator.validate(model, data, null);
        return record;
    }

    private record Args(String eruptName, String data, List<String> ids, String code, String form) {
    }

    @Override
    public AiChange preview(AiConfirm.Action action, JsonObject args) {
        Args it = GsonFactory.getGson().fromJson(args, Args.class);
        checkErupt(it.eruptName(), power -> switch (action) {
            case ADD -> power.isAdd();
            case EDIT -> power.isEdit();
            case DELETE -> power.isDelete();
            case OPERATE, COMMAND -> true;
        });
        EruptModel model = EruptCoreService.getEruptWithRemote(it.eruptName());
        return switch (action) {
            case ADD -> ModelChangePreview.all(each(it.data(), data -> modelChangePreview.add(model, this.valid(model, data, FieldPowerHandler.Scene.ADD))));
            case EDIT -> ModelChangePreview.all(each(it.data(), data -> modelChangePreview.edit(model, this.valid(model, data, FieldPowerHandler.Scene.EDIT))));
            case DELETE -> modelChangePreview.delete(model, it.ids());
            case OPERATE, COMMAND -> modelChangePreview.operate(model, this.operation(it.eruptName(), it.code()), it.ids(), it.form());
        };
    }

    // What the page would offer as a button that reaches a handler: a TPL operation only renders a template
    private static boolean callable(RowOperation operation) {
        return RowOperation.Type.ERUPT == operation.type() && !operation.operationHandler().isInterface()
                && ExprInvoke.getExpr(operation.show());
    }

    private RowOperation operation(String eruptName, String code) {
        return Arrays.stream(this.operable(eruptName).getErupt().rowOperation())
                .filter(it -> it.code().equals(code)).filter(EruptModelTools::callable).findFirst()
                .orElseThrow(() -> new EruptWebApiRuntimeException("No such row operation: " + code));
    }

    // The operation route asks for the model's menu and nothing more, so no single power is checked here.
    // An operation of a cloud node model runs on its node, behind the node's own handler: not reachable from here
    private EruptModel operable(String eruptName) {
        this.checkErupt(eruptName, power -> true);
        EruptModel model = EruptCoreService.getEruptWithRemote(eruptName);
        Erupts.requireTrue(null != model && !model.isRemote(), "Row operations of a cloud node model are not available to AI tools: " + eruptName);
        return model;
    }

    private record Operation(String code, String title, String tip, RowOperation.Mode mode, String ifExpr,
                             String confirm, List<FormField> form) {

        static Operation of(RowOperation operation) {
            return new Operation(operation.code(), operation.title(), StringUtils.trimToNull(operation.tip()), operation.mode(),
                    StringUtils.trimToNull(operation.ifExpr()),
                    StringUtils.isBlank(operation.callHint()) ? null : I18nTranslate.$translate(operation.callHint()),
                    void.class == operation.eruptClass() ? null
                            : EruptCoreService.getErupt(operation.eruptClass().getSimpleName()).getEruptFieldModels().stream()
                            .filter(it -> StringUtils.isNotBlank(it.getEruptField().edit().title())).map(FormField::of).toList());
        }
    }

    private record FormField(String name, String title, String type, boolean required) {

        static FormField of(EruptFieldModel field) {
            Edit edit = field.getEruptField().edit();
            return new FormField(field.getFieldName(), edit.title(), edit.type().name(), edit.notNull());
        }
    }

    // Enforce menu access + per-erupt power for the current user. Platform admins bypass user checks,
    // but the model-level power.ai() opt-out still blocks AI usage regardless of role.
    // Remote erupts skip the local power check — the owning node runs its own permission pipeline.
    private void checkErupt(String eruptName, Function<PowerObject, Boolean> powerCheck) {
        String token = requireToken();
        MetaUserinfo user = requireLogin(token);
        // Downstream permission handlers (e.g. UpmsPowerHandler) resolve the target erupt
        // from MetaContext; on AI threads it still holds the /ai/chat request meta, so
        // re-register it with the model being accessed (mirrors EruptSecurityInterceptor)
        MetaContext.register(new MetaErupt(eruptName, eruptName));
        EruptModel eruptModel = EruptCoreService.getEruptWithRemote(eruptName);
        if (null != eruptModel && !eruptModel.isRemote() && !eruptModel.getErupt().power().ai()) {
            throw new EruptWebApiRuntimeException("AI access is disabled for this Erupt model: " + eruptName);
        }
        if (user.isPlatformAdmin()) return;
        if (null == eruptUserService.getEruptMenuByValue(eruptName, token)) {
            throw new EruptWebApiRuntimeException("Current user has no access to this Erupt model: " + eruptName);
        }
        if (null == eruptModel || eruptModel.isRemote()) return;
        Erupts.powerLegal(eruptModel, powerCheck);
    }

    // Tools run on langchain4j's ForkJoinPool workers where no HttpServletRequest is bound;
    // pull identity from MetaContext (propagated by LlmCore.streamingChat) instead of the request scope
    private String requireToken() {
        String token = MetaContext.getToken();
        if (null == token || token.isBlank()) throw new EruptWebApiRuntimeException("Login required");
        return token;
    }

    private MetaUserinfo requireLogin(String token) {
        MetaUserinfo user = eruptUserService.getSimpleUserInfoByToken(token);
        if (null == user) throw new EruptWebApiRuntimeException("Login required");
        return user;
    }

}
