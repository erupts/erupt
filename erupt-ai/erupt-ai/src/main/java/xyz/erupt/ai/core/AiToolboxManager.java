package xyz.erupt.ai.core;

import com.google.gson.JsonElement;
import com.google.gson.JsonNull;
import com.google.gson.JsonParser;
import com.google.gson.JsonObject;
import dev.langchain4j.agent.tool.Tool;
import dev.langchain4j.agent.tool.ToolExecutionRequest;
import jakarta.annotation.Resource;
import lombok.Getter;
import lombok.SneakyThrows;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.fusesource.jansi.Ansi;
import org.springframework.aop.framework.AopProxyUtils;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.ApplicationContext;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Service;
import xyz.erupt.annotation.ai.AiConfirm;
import xyz.erupt.annotation.ai.AiToolbox;
import xyz.erupt.annotation.fun.ChoiceFetchHandler;
import xyz.erupt.annotation.fun.VLModel;
import xyz.erupt.core.config.GsonFactory;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Parameter;
import java.util.*;

import static org.fusesource.jansi.Ansi.ansi;

@Order(100)
@Service
@Slf4j
public class AiToolboxManager implements ApplicationRunner, ChoiceFetchHandler<Void> {

    @Resource
    private ApplicationContext applicationContext;

    @Getter
    private static final Map<String, Method> aiMethodMap = new LinkedHashMap<>();

    private static final Map<String, Object> aiMethodBeanMap = new HashMap<>();

    // tools of @AiToolbox(exposed = false): reachable through an McpAuthenticator grant only
    @Getter
    private static final Map<String, Method> grantedMethodMap = new LinkedHashMap<>();

    @Getter
    private static final List<Object> tools = new ArrayList<>();

    // tools of @AiToolbox(platform = true): never granted to a tenant user
    @Getter
    private static final Set<String> platformTools = new HashSet<>();


    // the tools of a toolbox, named as a grant and the model name them: its @Tool methods
    public static Set<String> toolNames(Class<?> toolbox) {
        Set<String> names = new HashSet<>();
        for (Method method : toolbox.getDeclaredMethods()) {
            if (method.isAnnotationPresent(Tool.class)) names.add(method.getName());
        }
        return Collections.unmodifiableSet(names);
    }

    private static Method method(String tool) {
        Method method = aiMethodMap.get(tool);
        return null != method ? method : grantedMethodMap.get(tool);
    }

    // null for a tool that changes nothing
    public static AiConfirm confirm(String tool) {
        Method method = method(tool);
        return null == method ? null : method.getAnnotation(AiConfirm.class);
    }

    // the toolbox a tool belongs to
    public static Object bean(String tool) {
        return aiMethodBeanMap.get(tool);
    }

    public static Object invoke(ToolExecutionRequest request) {
        return invoke(aiMethodMap.get(request.name()), request);
    }

    /**
     * Invokes an exposed or a granted tool; the caller has checked the grant allows it.
     */
    public static Object invokeGranted(ToolExecutionRequest request) {
        return invoke(method(request.name()), request);
    }

    /**
     * A list, a map or a bean that a client sent as JSON text ("[...]", "{...}") is read as that JSON: some
     * MCP clients stringify structured arguments. A string parameter keeps its text as it is.
     */
    static JsonElement structured(JsonElement value, Class<?> type) {
        if (null == value || !value.isJsonPrimitive() || !value.getAsJsonPrimitive().isString()) return value;
        if (CharSequence.class.isAssignableFrom(type) || type.isEnum() || type.isPrimitive() || Number.class.isAssignableFrom(type)
                || type == Boolean.class || type == Character.class) return value;
        String text = value.getAsString().trim();
        if (text.isEmpty() || "null".equals(text)) return JsonNull.INSTANCE;
        if (!(text.startsWith("[") || text.startsWith("{"))) return value;
        try {
            return JsonParser.parseString(text);
        } catch (RuntimeException e) {
            return value;
        }
    }

    // the arguments of a call, each as its parameter takes it. Only those the tool declares and in its order, whatever
    // the model sent: they are shown to the user who agrees to them
    public static JsonObject arguments(ToolExecutionRequest request) {
        JsonObject arguments = new JsonObject();
        if (StringUtils.isBlank(request.arguments())) return arguments;
        JsonObject given = GsonFactory.getGson().fromJson(request.arguments(), JsonObject.class);
        for (Parameter parameter : method(request.name()).getParameters()) {
            if (given.has(parameter.getName())) arguments.add(parameter.getName(), structured(given.get(parameter.getName()), parameter.getType()));
        }
        return arguments;
    }

    @SneakyThrows
    private static Object invoke(Method method, ToolExecutionRequest request) {
        if (null != method) {
            Object[] args = new Object[method.getParameterCount()];
            JsonObject jsonObject = arguments(request);
            for (int i = 0; i < method.getParameters().length; i++) {
                String paramName = method.getParameters()[i].getName();
                if (jsonObject.has(paramName)) {
                    args[i] = GsonFactory.getGson().fromJson(jsonObject.get(paramName), method.getGenericParameterTypes()[i]);
                }
            }
            try {
                return method.invoke(aiMethodBeanMap.get(request.name()), args);
            } catch (InvocationTargetException e) {
                // the tool's own exception: the reflection wrapper has no message, and that is what the model is told
                throw e.getTargetException();
            }
        }
        return null;
    }

    @Override
    public void run(ApplicationArguments args) {
        applicationContext.getBeansWithAnnotation(AiToolbox.class).values().forEach(bean -> {
            Object target = AopProxyUtils.getSingletonTarget(bean);
            Object realBean = target != null ? target : bean;
            AiToolbox toolbox = realBean.getClass().getAnnotation(AiToolbox.class);
            boolean exposed = toolbox.exposed();
            if (exposed) tools.add(realBean);
            for (Method method : realBean.getClass().getDeclaredMethods()) {
                if (method.isAnnotationPresent(Tool.class)) {
                    (exposed ? aiMethodMap : grantedMethodMap).put(method.getName(), method);
                    aiMethodBeanMap.put(method.getName(), realBean);
                    if (toolbox.platform()) platformTools.add(method.getName());
                }
            }
        });
        if (aiMethodMap.isEmpty()) {
            log.info("AiToolbox initialized, 0 tool(s) registered");
        } else {
            Map<String, List<String>> classMethodMap = new java.util.LinkedHashMap<>();
            aiMethodBeanMap.forEach((name, bean) ->
                    classMethodMap.computeIfAbsent(bean.getClass().getSimpleName(), k -> new ArrayList<>()).add(name));
            StringBuilder sb = new StringBuilder("AiToolbox initialized, ")
                    .append(ansi().fgBright(Ansi.Color.CYAN).a(aiMethodMap.size()).reset())
                    .append(" tool(s) registered:");
            List<String> classes = new ArrayList<>(classMethodMap.keySet());
            for (int i = 0; i < classes.size(); i++) {
                String className = classes.get(i);
                String methods = String.join(", ", classMethodMap.get(className));
                sb.append("\n  ")
                        .append(ansi().fgBright(Ansi.Color.BLACK).a(i == classes.size() - 1 ? "└─ " : "├─ ").reset())
                        .append(ansi().fg(Ansi.Color.CYAN).a(className).reset())
                        .append(ansi().fgBright(Ansi.Color.BLACK).a(" [").reset())
                        .append(ansi().fgBright(Ansi.Color.BLACK).a(methods).reset())
                        .append(ansi().fgBright(Ansi.Color.BLACK).a("]").reset());
            }
            log.info(sb.toString());
        }
    }

    @Override
    public List<VLModel> fetch(String[] params) {
        return AiToolboxManager.getAiMethodMap().keySet().stream()
                .map(name -> new VLModel(name, name))
                .toList();
    }

}
