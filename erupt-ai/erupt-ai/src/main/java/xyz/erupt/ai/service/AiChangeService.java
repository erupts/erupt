package xyz.erupt.ai.service;

import com.google.gson.JsonObject;
import dev.langchain4j.agent.tool.ToolExecutionRequest;
import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import xyz.erupt.ai.constants.AiConst;
import xyz.erupt.ai.constants.ConfirmAnswer;
import xyz.erupt.ai.core.AiToolboxManager;
import xyz.erupt.ai.vo.ChangeConfirm;
import xyz.erupt.annotation.ai.AiConfirm;
import xyz.erupt.core.ai.AiChange;
import xyz.erupt.core.ai.AiChangePreview;
import xyz.erupt.core.config.GsonFactory;
import xyz.erupt.core.constant.EruptConst;
import xyz.erupt.core.context.MetaContext;
import xyz.erupt.core.i18n.I18nTranslate;
import xyz.erupt.upms.event.OperateEvent;

import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.function.Supplier;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * Runs the tools of the toolbox. One marked {@link AiConfirm} is put to the user first, where there is one to
 * ask, and written to the operation log whatever comes of it.
 *
 * @author YuePeng
 */
@Slf4j
@Service
public class AiChangeService {

    private static final String LOG_IDS = "ids", LOG_MCP = "/mcp", EXTERNAL = "The AI wants to call an external tool";

    // the length a value is logged up to
    // of a value, and what is looked at for it: searching all of a long one would hold the thread
    private static final int MAX_LOGGED = 300, MAX_MASKED = 2000;

    // shortcut: the usual ways to write a secret into a command or a body; one written any other way is logged as it is
    private static final String SECRET = "[\\w-]{0,40}(?:token|secret|password|passwd|pwd|credential|(?:api|access|private)[_-]?key)[\\w-]{0,40}", VALUE = "(?:\"[^\"]*(?:\"|$)|'[^']*(?:'|$)|[^\\s\"',;&]+)";

    private static final Pattern SECRETS = Pattern.compile("(" + SECRET + "[\"']?\\s*[=:]\\s*|--?" + SECRET + "\\s+|authorization[\"']?\\s*[=:]\\s*[\"']?(?:\\w+\\s+)?|bearer\\s+)" + VALUE, Pattern.CASE_INSENSITIVE);

    private static final Pattern URL_SECRET = Pattern.compile("(://[^\\s/:@]*:)[^\\s/@]+(?=@)");

    @Resource
    private ApplicationEventPublisher eventPublisher;

    /**
     * @param ask shows a change to the user and waits for the answer, null where nobody is there to ask
     */
    public Object invoke(ToolExecutionRequest request, Function<ChangeConfirm, ConfirmAnswer> ask) {
        AiConfirm confirm = AiToolboxManager.confirm(request.name());
        if (null == confirm) return AiToolboxManager.invokeGranted(request);
        return this.guard(confirm.value(), request.name(), confirm.title().isEmpty() ? null : I18nTranslate.$translate(confirm.title()), () -> {
            JsonObject args = AiToolboxManager.arguments(request);
            return AiToolboxManager.bean(request.name()) instanceof AiChangePreview it ? it.preview(confirm.value(), args) : raw(null, null, args);
        }, Set.of(confirm.unlogged())::contains, () -> AiToolboxManager.invokeGranted(request), ask);
    }

    /**
     * A tool of an external MCP server that does not call itself read-only: what it does is not known here.
     */
    public Object external(String server, ToolExecutionRequest request, Supplier<Object> tool, Function<ChangeConfirm, ConfirmAnswer> ask) {
        return this.guard(AiConfirm.Action.OPERATE, request.name(), I18nTranslate.$translate(EXTERNAL), () -> raw(server, request.name(),
                StringUtils.isBlank(request.arguments()) ? new JsonObject() : GsonFactory.getGson().fromJson(request.arguments(), JsonObject.class)), it -> true, tool, ask);
    }

    private Object guard(AiConfirm.Action action, String tool, String title, Supplier<AiChange> preview, Predicate<String> unlogged, Supplier<Object> run, Function<ChangeConfirm, ConfirmAnswer> ask) {
        AiChange change;
        try {
            change = preview.get();
        } catch (RuntimeException e) {
            // refused before anybody was asked: what it was about is not known for sure, that it was tried is
            this.record(action, tool, new AiChange(null, null, List.of(), List.of(), null), unlogged, message(e), 0);
            throw e;
        }
        ConfirmAnswer answer = null == ask ? ConfirmAnswer.AGREED : ask.apply(new ChangeConfirm(UUID.randomUUID(), tool, action, title, change));
        if (ConfirmAnswer.AGREED != answer) {
            this.record(action, tool, change, unlogged, I18nTranslate.$translate(answer.getReason()), 0);
            return "Nothing was changed: " + answer.getReason() + ". Do not try again unless the user asks for it.";
        }
        long start = System.currentTimeMillis();
        String error = null;
        try {
            return run.get();
        } catch (Throwable e) {
            error = message(e);
            throw e;
        } finally {
            this.record(action, tool, change, unlogged, error, System.currentTimeMillis() - start);
        }
    }

    private void record(AiConfirm.Action action, String tool, AiChange change, Predicate<String> unlogged, String error, long time) {
        JsonObject before = new JsonObject(), param = new JsonObject();
        List<String> ids = change.rows().stream().map(AiChange.Row::id).filter(Objects::nonNull).toList();
        if (!ids.isEmpty()) param.add(LOG_IDS, GsonFactory.getGson().toJsonTree(ids));
        change.fields().forEach(it -> {
            if (null != it.before()) before.addProperty(it.name(), logged(it.before()));
            param.addProperty(it.name(), null != it.after() && unlogged.test(it.name()) ? "(" + it.after().length() + ")" : logged(it.after()));
        });
        Object chatId = MetaContext.getVars().get(AiConst.VAR_CHAT_ID);
        try {
            eventPublisher.publishEvent(new OperateEvent(String.join(" | ", Stream.of("AI " + action, StringUtils.defaultString(change.model(), tool), change.operation()).filter(StringUtils::isNotBlank).toList()),
                    null == chatId ? LOG_MCP : AiConst.AI_CHAT + "?chatId=" + chatId, before, param, error, time));
        } catch (RuntimeException e) {
            // the change is made already: a log that fails must not tell the model otherwise
            log.error("The operation log of an AI change was not written", e);
        }
    }

    private static String message(Throwable e) {
        return logged(StringUtils.defaultIfBlank(e.getMessage(), e.toString()));
    }

    // whoever reads the log is not always who may read the secret
    static String logged(String value) {
        return null == value ? null : StringUtils.abbreviate(SECRETS.matcher(URL_SECRET.matcher(StringUtils.left(value, MAX_MASKED)).replaceAll("$1" + EruptConst.PASSWORD_PLACEHOLDER)).replaceAll("$1" + EruptConst.PASSWORD_PLACEHOLDER), MAX_LOGGED);
    }

    // the arguments as they are, a name such as skillName in words
    private static AiChange raw(String model, String operation, JsonObject args) {
        return new AiChange(model, operation, List.of(), args.entrySet().stream().map(it -> new AiChange.Field(it.getKey(),
                I18nTranslate.$translate(String.join(" ", StringUtils.splitByCharacterTypeCamelCase(StringUtils.capitalize(it.getKey())))), null,
                it.getValue().isJsonNull() ? null : it.getValue().isJsonPrimitive() ? it.getValue().getAsString() : it.getValue().toString())).toList(), null);
    }

}
