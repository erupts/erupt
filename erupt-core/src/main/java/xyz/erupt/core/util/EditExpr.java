package xyz.erupt.core.util;

import com.google.gson.JsonObject;
import xyz.erupt.annotation.EruptField;
import xyz.erupt.annotation.config.Match;
import xyz.erupt.annotation.sub_field.Edit;
import xyz.erupt.annotation.sub_field.EditType;
import xyz.erupt.annotation.sub_field.sub_edit.OnChange;
import xyz.erupt.core.config.GsonFactory;
import xyz.erupt.core.proxy.AnnotationProcess;
import xyz.erupt.linq.lambda.LambdaInfo;
import xyz.erupt.linq.lambda.LambdaSee;
import xyz.erupt.linq.lambda.SFunction;

import java.lang.reflect.Method;

/**
 * What {@link OnChange#buildEditExpr} answers for a field whose control follows another field: the
 * control to draw it with from now on. The form swaps the control in place and, the old value
 * being of the old control, empties the field; a record just read keeps its value and shows it
 * in the control its own values ask for.
 * <p>
 * The field itself stays one column of text: a number, a switch, a date or a list of tags is
 * stored the way its control writes it, a key/value map as JSON.
 *
 * @author YuePeng
 * date 2026-12-12
 */
public final class EditExpr {

    private static final String TYPE = LambdaSee.method(Edit::type);

    private static final String DESC = LambdaSee.method(Edit::desc);

    // how @Match writes "of this type" on an attribute of @Edit
    private static final String BY_TYPE = "#item.type()";

    private EditExpr() {
    }

    /** The control of the type, set up with the type's defaults */
    public static String type(EditType type) {
        JsonObject json = new JsonObject();
        json.addProperty(TYPE, type.name());
        return like(AnnotationProcess.jsonToAnnotation(Edit.class, json));
    }

    /**
     * The control another field is declared with: a field of any class, there only to describe
     * the control (its type and what the type is set up with).
     */
    public static <T, R> String like(SFunction<T, R> field) {
        LambdaInfo info = LambdaSee.info(field);
        EruptField eruptField = ReflectUtil.findClassField(info.getClazz(), info.getField()).getAnnotation(EruptField.class);
        if (null == eruptField) throw new IllegalArgumentException(info.getClazz().getSimpleName() + "." + info.getField() + " has no @EruptField");
        return like(eruptField.edit());
    }

    /** The hint under the field, as it is: a text already in the user's language */
    public static String desc(String desc) {
        return "edit." + DESC + "=" + GsonFactory.getGson().toJson(null == desc ? "" : desc);
    }

    /** Several of the above, applied in turn */
    public static String all(String... exprs) {
        return String.join(";", exprs);
    }

    /** The control the {@code @Edit} describes: its type and what the type is set up with */
    public static String like(Edit edit) {
        JsonObject all = AnnotationProcess.annotationToJsonByReflect(edit), shape = new JsonObject();
        if (EditType.AUTO == edit.type()) {
            // a field that names no type is text here: there is no model field to tell it by
            all.addProperty(TYPE, EditType.INPUT.name());
            all = AnnotationProcess.annotationToJsonByReflect(AnnotationProcess.jsonToAnnotation(Edit.class, all));
        }
        shape.add(TYPE, all.get(TYPE));
        for (Method method : Edit.class.getDeclaredMethods()) {
            // what a type is set up with is written for that type alone
            Match match = method.getAnnotation(Match.class);
            if (method.getReturnType().isAnnotation() && null != match && match.value().contains(BY_TYPE) && all.has(method.getName())) {
                shape.add(method.getName(), all.get(method.getName()));
            }
        }
        return "Object.assign(edit," + shape + ")";
    }

}
