package xyz.erupt.core.invoke;

import xyz.erupt.annotation.fun.FieldPowerHandler;
import xyz.erupt.annotation.fun.FieldPowerHandler.Access;
import xyz.erupt.annotation.fun.FieldPowerHandler.Scene;
import xyz.erupt.core.context.MetaContext;
import xyz.erupt.core.util.EruptSpringUtil;
import xyz.erupt.core.util.Erupts;

import java.util.*;
import java.util.function.Supplier;

/**
 * Field-level permissions, asked of every registered {@link FieldPowerHandler}. A field restricted
 * by several handlers takes the strictest access of each scene. The answer is kept for the rest of
 * the request: the field proxy asks once per annotation read, many times over.
 *
 * @author YuePeng
 * date 2026-12-05
 */
public class FieldPowerInvoke {

    private static final List<Class<? extends FieldPowerHandler>> handlers = new ArrayList<>();

    private static final String CACHE = FieldPowerInvoke.class.getName();

    public static final String MARK = "***";

    // set while rows are read for a file rather than for the screen
    private static final ThreadLocal<Boolean> exporting = new ThreadLocal<>();

    // set while a record is opened for an edit form rather than to be read
    private static final ThreadLocal<Boolean> editing = new ThreadLocal<>();

    public static void register(Class<? extends FieldPowerHandler> handler) {
        if (!handlers.contains(handler)) handlers.add(handler);
    }

    // null when the scene leaves the field fully the user's
    public static Access access(String erupt, String field, Scene scene) {
        if (handlers.isEmpty()) return null;
        Map<Scene, Access> scenes = restrict(erupt).get(field);
        return null == scenes ? null : scenes.get(scene);
    }

    // the scene the rows being read are for: a list, unless an export is under way
    public static Scene reading() {
        return Boolean.TRUE.equals(exporting.get()) ? Scene.EXPORT : Scene.LIST;
    }

    // reads rows as an export does: columns, values and order follow the EXPORT scene
    public static <T> T export(Supplier<T> read) {
        Boolean before = exporting.get();
        exporting.set(true);
        try {
            return read.get();
        } finally {
            if (null == before) exporting.remove();
            else exporting.set(before);
        }
    }

    // opens a record as an edit form does: what it shows follows the EDIT scene as well as DETAIL
    public static <T> T edit(Supplier<T> open) {
        Boolean before = editing.get();
        editing.set(true);
        try {
            return open.get();
        } finally {
            if (null == before) editing.remove();
            else editing.set(before);
        }
    }

    // how an opened record shows the field: as its detail does, and no more than its edit form may when opened for one
    public static Access opened(String erupt, String field) {
        Access detail = access(erupt, field, Scene.DETAIL);
        if (!Boolean.TRUE.equals(editing.get())) return detail;
        // a field the edit only requires is shown as the detail shows it
        Access edit = access(erupt, field, Scene.EDIT);
        return Access.strict(detail, Access.REQUIRED == edit ? null : edit);
    }

    // whether the user gets the field out of the scene's rows, or with its value masked there
    public static boolean veiled(String erupt, String field, Scene scene) {
        Access access = access(erupt, field, scene);
        return Access.HIDDEN == access || Access.MASKED == access;
    }

    /**
     * Whether the field is closed to the user's add (true) or edit (false): the write scene
     * restricts it (unless only to require it), or the record does not show it in full, for a value one cannot read is not
     * one to overwrite.
     */
    public static boolean locks(String erupt, String field, boolean add) {
        Access access = access(erupt, field, add ? Scene.ADD : Scene.EDIT);
        return (null != access && Access.REQUIRED != access) || veiled(erupt, field, Scene.DETAIL);
    }

    // whether the user's write in the scene may not leave the field empty
    public static boolean required(String erupt, String field, Scene scene) {
        return Access.REQUIRED == access(erupt, field, scene);
    }

    // An edit that sets fields straight onto the stored entity (board, calendar, gantt) asks this
    // first: it passes only when the user may edit every field it sets
    public static void requireWritable(String erupt, String... fields) {
        for (String field : fields) {
            if (null != field && !field.isEmpty()) Erupts.powerLegal(!locks(erupt, field, false));
        }
    }

    /**
     * A value as a user it is masked for gets it. A text keeps its ends ("138****1234"; an e-mail
     * keeps its domain), enough to tell two records apart but not to use the value; anything else
     * (a number, a date, a reference) has no ends to keep and becomes the bare mark.
     */
    public static Object mask(Object value) {
        if (null == value) return null;
        if (!(value instanceof String text)) return MARK;
        int at = text.indexOf('@');
        if (at > 0) return mask(text.substring(0, at)) + text.substring(at);
        int covered = Math.max((text.length() + 2) / 3, Math.min(text.length(), 2));
        int head = (text.length() - covered) / 2;
        return text.substring(0, head) + "*".repeat(covered) + text.substring(head + covered);
    }

    @SuppressWarnings("unchecked")
    public static Map<String, Map<Scene, Access>> restrict(String erupt) {
        if (handlers.isEmpty()) return Collections.emptyMap();
        Map<String, Map<String, Map<Scene, Access>>> cache = (Map<String, Map<String, Map<Scene, Access>>>)
                MetaContext.getVars().computeIfAbsent(CACHE + MetaContext.getToken(), k -> new HashMap<>());
        return cache.computeIfAbsent(erupt, it -> {
            Map<String, Map<Scene, Access>> merged = new HashMap<>();
            for (Class<? extends FieldPowerHandler> handler : handlers) {
                EruptSpringUtil.getBean(handler).restrict(it).forEach((field, scenes) -> scenes.forEach((scene, access) ->
                        merged.computeIfAbsent(field, f -> new EnumMap<>(Scene.class)).merge(scene, access, Access::strict)));
            }
            return merged;
        });
    }

}
