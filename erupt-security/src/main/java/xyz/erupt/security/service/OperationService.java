package xyz.erupt.security.service;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;
import com.google.gson.JsonPrimitive;
import jakarta.annotation.Resource;
import jakarta.persistence.EntityManager;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.transaction.Transactional;
import org.apache.commons.lang3.StringUtils;
import org.apache.commons.lang3.exception.ExceptionUtils;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.util.HtmlUtils;
import xyz.erupt.annotation.sub_erupt.RowOperation;
import xyz.erupt.annotation.sub_field.EditType;
import xyz.erupt.core.annotation.EruptRecordOperate;
import xyz.erupt.core.annotation.EruptRouter;
import xyz.erupt.core.constant.EruptConst;
import xyz.erupt.core.constant.EruptRestPath;
import xyz.erupt.core.context.MetaContext;
import xyz.erupt.core.context.OldEntityTL;
import xyz.erupt.core.service.EruptCoreService;
import xyz.erupt.core.util.EruptSpringUtil;
import xyz.erupt.core.view.EruptFieldModel;
import xyz.erupt.core.view.EruptModel;
import xyz.erupt.linq.lambda.LambdaSee;
import xyz.erupt.security.config.EruptSecurityProp;
import xyz.erupt.security.model.ReqBody;
import xyz.erupt.security.tl.RequestBodyTL;
import xyz.erupt.upms.constant.EruptReqHeaderConst;
import xyz.erupt.upms.event.OperateEvent;
import xyz.erupt.upms.model.EruptMenu;
import xyz.erupt.upms.model.log.EruptOperateLog;
import xyz.erupt.upms.service.EruptContextService;
import xyz.erupt.upms.util.IpUtil;

import java.util.Arrays;
import java.util.Date;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * @author YuePeng
 * date 2022/7/10 21:39
 */
@Service
public class OperationService {

    // text fields that hold a secret without being a PASSWORD field, such as the secret of an Open API app
    private static final Pattern SECRET_NAME = Pattern.compile("(password|passwd|pwd|secret|token|credential|(api|private|secret|access)[_-]?key)[0-9AB]?$", Pattern.CASE_INSENSITIVE);

    private static final String VALUE = "value", OPERATION_PARAM = "param";

    @Resource
    private EntityManager entityManager;

    @Resource
    private EruptSecurityProp eruptSecurityProp;

    @Resource
    private HttpServletRequest request;

    @Resource
    private EruptContextService eruptContextService;

    @Transactional
    public void record(Object handler, Exception ex) {
        if (eruptSecurityProp.isRecordOperateLog()) {
            if (handler instanceof HandlerMethod handlerMethod) {
                Optional.ofNullable(handlerMethod.getMethodAnnotation(EruptRecordOperate.class)).ifPresent(eruptRecordOperate -> {
                    EruptOperateLog operate = new EruptOperateLog();
                    if (eruptRecordOperate.dynamicConfig().isInterface()) {
                        operate.setApiName(eruptRecordOperate.value());
                    } else {
                        String eruptName = request.getHeader(EruptReqHeaderConst.ERUPT_HEADER_KEY);
                        eruptName = Optional.ofNullable(eruptName).orElse(request.getParameter(EruptReqHeaderConst.URL_ERUPT_PARAM_KEY));
                        EruptRecordOperate.DynamicConfig dynamicConfig = EruptSpringUtil.getBean(eruptRecordOperate.dynamicConfig());
                        if (!dynamicConfig.canRecord(eruptName, handlerMethod.getMethod())) return;
                        operate.setApiName(dynamicConfig.naming(eruptRecordOperate.value(),
                                Optional.ofNullable(eruptContextService.getCurrentEruptMenu()).orElse(new EruptMenu()).getName(),
                                eruptName, handlerMethod.getMethod()));
                    }
                    operate.setIp(IpUtil.getIpAddr(request));
                    operate.setRegion(IpUtil.getCityInfo(operate.getIp()));
                    operate.setStatus(true);
                    operate.setReqMethod(request.getMethod());
                    operate.setReqAddr(request.getRequestURL().toString());
                    operate.setOperateUser(MetaContext.getUser().getName());
                    operate.setCreateTime(new Date());
                    ReqBody reqBody = RequestBodyTL.get();
                    operate.setTotalTime(null == reqBody ? 0 : operate.getCreateTime().getTime() - reqBody.getDate());
                    Optional.ofNullable(ex).ifPresent(e -> {
                        String errorInfo = ExceptionUtils.getStackTrace(e);
                        operate.setErrorInfo(errorInfo.length() > 4000 ? errorInfo.substring(0, 4000) : errorInfo);
                        operate.setStatus(false);
                    });
                    Object param = null == reqBody ? null : reqBody.getBody();
                    operate.setBeforeData(this.masked(OldEntityTL.get()));
                    operate.setReqParam(null == param ? findRequestParamVal(request) : this.masked(param.toString()));
                    OldEntityTL.remove();
                    RequestBodyTL.remove();
                    entityManager.persist(operate);
                });
            }
        }
    }

    // a transaction of its own: what did not happen is logged as well
    @EventListener
    @Transactional(Transactional.TxType.REQUIRES_NEW)
    public void record(OperateEvent event) {
        if (!eruptSecurityProp.isRecordOperateLog()) return;
        EruptOperateLog operate = new EruptOperateLog();
        operate.setApiName(event.name());
        operate.setReqAddr(event.address());
        operate.setOperateUser(MetaContext.getUser().getName());
        operate.setCreateTime(new Date());
        operate.setTotalTime(event.time());
        operate.setStatus(null == event.error());
        operate.setErrorInfo(StringUtils.left(HtmlUtils.htmlEscape(StringUtils.defaultString(event.error())), 4000));
        mask(event.before(), null);
        mask(event.param(), null);
        operate.setBeforeData(event.before().isEmpty() ? null : event.before().toString());
        operate.setReqParam(event.param().toString());
        entityManager.persist(operate);
    }

    private String findRequestParamVal(HttpServletRequest request) {
        if (!request.getParameterMap().isEmpty()) {
            StringBuilder sb = new StringBuilder();
            request.getParameterMap().forEach((key, value) -> sb.append(key).append("=")
                    .append(SECRET_NAME.matcher(key).find() ? EruptConst.PASSWORD_PLACEHOLDER : Arrays.toString(value)).append("\n"));
            return sb.toString();
        }
        return null;
    }

    // The log is open to whoever holds its menu, so no secret a request carried may be read from it
    private String masked(String body) {
        if (StringUtils.isBlank(body)) return body;
        JsonElement json;
        try {
            json = JsonParser.parseString(body);
        } catch (JsonParseException e) {
            return "(invalid JSON, not recorded)";
        }
        EruptModel model = this.servedErupt();
        mask(json, model);
        // the form of a row operation: {"ids": [], "param": {}}
        String operation = EruptRouter.VerifyHandler.pathVariable(request, LambdaSee.method(RowOperation::code));
        if (null != model && null != operation && json.isJsonObject()) {
            Arrays.stream(model.getErupt().rowOperation()).filter(it -> operation.equals(it.code())).findFirst()
                    .ifPresent(it -> mask(json.getAsJsonObject().get(OPERATION_PARAM), EruptCoreService.getErupt(it.eruptClass().getSimpleName())));
        }
        return json.toString();
    }

    private EruptModel servedErupt() {
        String eruptName = EruptRouter.VerifyHandler.pathVariable(request, EruptRestPath.ERUPT_VAR);
        if (null == eruptName) return null;
        try {
            return EruptCoreService.getEruptWithRemoteModel(eruptName);
        } catch (Exception e) {
            // a node that is down: the names of the fields still tell
            return null;
        }
    }

    private static void mask(JsonElement json, EruptModel model) {
        if (null == json) return;
        if (json.isJsonArray()) {
            json.getAsJsonArray().forEach(it -> mask(it, model));
        } else if (json.isJsonObject()) {
            JsonObject data = json.getAsJsonObject();
            boolean secretValue = holdsSecret(data, model);
            for (Map.Entry<String, JsonElement> entry : data.entrySet()) {
                EruptFieldModel field = null == model ? null : model.getEruptFieldMap().get(entry.getKey());
                if (entry.getValue().isJsonNull()) continue;
                if (isPassword(field) || isText(entry.getValue()) && SECRET_NAME.matcher(entry.getKey()).find()
                        || secretValue && VALUE.equals(entry.getKey())) {
                    entry.setValue(new JsonPrimitive(EruptConst.PASSWORD_PLACEHOLDER));
                } else {
                    mask(entry.getValue(), null == field || null == field.getFieldReturnName() ? null : EruptCoreService.getErupt(field.getFieldReturnName()));
                }
            }
        }
    }

    // A value whose name stands beside it: an edited cell {"field", "value"}, a configuration item {"key", "type", "secret", "value"}
    private static boolean holdsSecret(JsonObject data, EruptModel model) {
        JsonElement field = data.get("field"), key = data.get("key"), secret = data.get("secret");
        return isText(field) && (SECRET_NAME.matcher(field.getAsString()).find()
                || null != model && isPassword(model.getEruptFieldMap().get(field.getAsString())))
                || isText(key) && SECRET_NAME.matcher(key.getAsString()).find()
                || new JsonPrimitive(EditType.PASSWORD.name()).equals(data.get("type"))
                || new JsonPrimitive(true).equals(secret);
    }

    private static boolean isPassword(EruptFieldModel field) {
        return null != field && null != field.getEruptField() && EditType.PASSWORD == field.getEruptField().edit().type();
    }

    private static boolean isText(JsonElement value) {
        return null != value && value.isJsonPrimitive() && value.getAsJsonPrimitive().isString();
    }

}
