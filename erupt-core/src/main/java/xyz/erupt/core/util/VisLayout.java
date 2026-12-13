package xyz.erupt.core.util;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import org.apache.commons.lang3.StringUtils;
import xyz.erupt.annotation.Erupt;
import xyz.erupt.annotation.Vis;
import xyz.erupt.annotation.vis.*;
import xyz.erupt.core.exception.EruptWebApiRuntimeException;
import xyz.erupt.core.i18n.I18nTranslate;
import xyz.erupt.core.proxy.JsonAnnotationProxy;
import xyz.erupt.core.scope.EruptScopeService;
import xyz.erupt.core.view.EruptFieldModel;
import xyz.erupt.core.view.EruptModel;
import xyz.erupt.linq.lambda.LambdaSee;
import xyz.erupt.linq.lambda.SFunction;

import java.lang.annotation.Annotation;
import java.lang.reflect.Method;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * A view a user draws over a model at runtime instead of declaring it with {@code @Vis}: the
 * JSON of a {@code @Vis} (its type and the members of that type's view annotation), checked
 * here and turned into a {@link Vis} the view writes can act on.
 * <p>
 * A layout may only name fields the user can read, and a field the view writes back (a board's
 * column, a calendar's or a gantt's dates) must be one the edit form lets the user change. The
 * members that run code or reach other models (a gantt's tree and dependencies, templates,
 * cubes) are not offered.
 *
 * @author YuePeng
 * date 2026/12/04
 */
public final class VisLayout {

    // an interface, so the model scanner (concrete classes only) never registers it
    @Erupt(name = "VisLayout", vis = @Vis(title = ""))
    private interface Template {
    }

    private static final Vis TEMPLATE = Template.class.getAnnotation(Erupt.class).vis()[0];

    // the view annotation a layout type configures, the members written back, the members not offered
    private record Spec(SFunction<Vis, ? extends Annotation> view, Set<String> writes, Set<String> hidden) {

        static Spec of(SFunction<Vis, ? extends Annotation> view, Stream<String> writes, Stream<String> hidden) {
            return new Spec(view, writes.collect(Collectors.toSet()), hidden.collect(Collectors.toSet()));
        }

    }

    private static final Map<Vis.Type, Spec> SPECS = Map.of(
            Vis.Type.TABLE, Spec.of(Vis::tableView, Stream.empty(), Stream.empty()),
            Vis.Type.CARD, Spec.of(Vis::cardView, Stream.empty(), Stream.empty()),
            Vis.Type.BOARD, Spec.of(Vis::boardView,
                    Stream.of(LambdaSee.method(BoardView::groupField), LambdaSee.method(BoardView::swimlaneField)), Stream.empty()),
            Vis.Type.CALENDAR, Spec.of(Vis::calendarView,
                    Stream.of(LambdaSee.method(CalendarView::dateField), LambdaSee.method(CalendarView::endDateField)), Stream.empty()),
            Vis.Type.GANTT, Spec.of(Vis::ganttView,
                    Stream.of(LambdaSee.method(GanttView::startDateField), LambdaSee.method(GanttView::endDateField)),
                    Stream.of(LambdaSee.method(GanttView::pidField), LambdaSee.method(GanttView::dependencyField))),
            Vis.Type.TIMELINE, Spec.of(Vis::timelineView, Stream.empty(), Stream.empty()),
            Vis.Type.MAP, Spec.of(Vis::mapView, Stream.empty(), Stream.empty()),
            // the sheet has no settings: every cell is the form's own control
            Vis.Type.SHEET, Spec.of(null, Stream.empty(), Stream.empty())
    );

    // a count a layout may set (a board's WIP limit)
    private static final int MAX_COUNT = 1000;

    private VisLayout() {
    }

    /**
     * Check a layout and make it a view.
     *
     * @param layout the {@code @Vis} JSON: {@code {"type": "BOARD", "boardView": {"groupField": "status"}}}
     * @param code   the code the view goes by, which its writes send back
     * @param title  the title shown for it
     * @throws EruptWebApiRuntimeException when the layout names a type, member, field or value it may not
     */
    public static Vis resolve(EruptModel eruptModel, JsonElement layout, String code, String title) {
        if (null == layout || !layout.isJsonObject()) throw illegal();
        JsonObject source = layout.getAsJsonObject();
        String typeMember = LambdaSee.method(Vis::type);
        Vis.Type type = enumValue(Vis.Type.class, source.get(typeMember));
        Spec spec = SPECS.get(type);
        if (null == spec) throw illegal();
        JsonObject json = new JsonObject();
        json.addProperty(typeMember, type.name());
        json.addProperty(LambdaSee.method(Vis::code), code);
        json.addProperty(LambdaSee.method(Vis::title), title);
        if (null != spec.view()) {
            String member = LambdaSee.method(spec.view());
            Class<?> view = method(Vis.class, member).getReturnType();
            JsonElement given = source.get(member);
            if (null != given && !given.isJsonNull() && !given.isJsonObject()) throw illegal();
            JsonObject settings = new JsonObject();
            if (null != given && given.isJsonObject()) {
                for (Map.Entry<String, JsonElement> entry : given.getAsJsonObject().entrySet()) {
                    if (spec.hidden().contains(entry.getKey())) throw illegal();
                    if (entry.getValue().isJsonNull()) continue;
                    Method setting = method(view, entry.getKey());
                    settings.add(entry.getKey(), value(eruptModel, setting, entry.getValue(), spec.writes().contains(entry.getKey())));
                }
            }
            // a member without a default (a board's column, a calendar's date) must be named
            for (Method setting : view.getDeclaredMethods()) {
                if (null == setting.getDefaultValue() && !settings.has(setting.getName())) throw illegal();
            }
            json.add(member, settings);
        }
        return JsonAnnotationProxy.proxy(TEMPLATE, json);
    }

    private static JsonElement value(EruptModel eruptModel, Method setting, JsonElement value, boolean written) {
        if (!value.isJsonPrimitive()) throw illegal();
        JsonPrimitive primitive = value.getAsJsonPrimitive();
        Class<?> type = setting.getReturnType();
        if (type == String.class) {
            // the only strings a view annotation holds are field names
            String name = primitive.getAsString();
            if (name.isEmpty()) {
                if (null == setting.getDefaultValue()) throw illegal();
                return primitive;
            }
            EruptFieldModel field = eruptModel.getEruptFieldMap().get(name);
            if (null == field || !readable(field)) throw illegal();
            if (written && !writable(eruptModel, field)) throw illegal();
            return primitive;
        } else if (type == boolean.class) {
            if (!primitive.isBoolean()) throw illegal();
            return primitive;
        } else if (type == int.class) {
            if (!primitive.isNumber()) throw illegal();
            double number = primitive.getAsDouble();
            if (number != Math.rint(number) || number < 0 || number > MAX_COUNT) throw illegal();
            return new JsonPrimitive((int) number);
        } else if (type.isEnum()) {
            return new JsonPrimitive(enumValue(type.asSubclass(Enum.class), primitive).name());
        }
        throw illegal();
    }

    // the edit form offers the field and lets it be changed, and no scope owns it
    private static boolean writable(EruptModel eruptModel, EruptFieldModel field) {
        return StringUtils.isNotBlank(field.getEruptField().edit().title())
                && !field.getEruptField().edit().readonly().edit()
                && !EruptScopeService.boundFields(eruptModel).contains(field.getFieldName());
    }

    private static <E extends Enum<E>> E enumValue(Class<E> type, JsonElement value) {
        if (null == value || !value.isJsonPrimitive() || !value.getAsJsonPrimitive().isString()) throw illegal();
        for (E constant : type.getEnumConstants()) {
            if (constant.name().equals(value.getAsString())) return constant;
        }
        throw illegal();
    }

    private static Method method(Class<?> type, String name) {
        try {
            return type.getDeclaredMethod(name);
        } catch (NoSuchMethodException e) {
            throw illegal();
        }
    }

    private static EruptWebApiRuntimeException illegal() {
        return new EruptWebApiRuntimeException(I18nTranslate.$translate("Illegal view layout"));
    }

    // the fields its user can already read in the table: a column, or a search entry
    private static boolean readable(EruptFieldModel field) {
        return field.getEruptField().views().length > 0 || field.getEruptField().edit().search().value();
    }

}
