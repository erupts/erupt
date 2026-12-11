package xyz.erupt.core.view;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import xyz.erupt.annotation.fun.FieldPowerHandler;
import xyz.erupt.core.config.GsonFactory;
import xyz.erupt.core.invoke.FieldPowerInvoke;
import lombok.Getter;
import lombok.Setter;
import xyz.erupt.annotation.EruptField;
import xyz.erupt.annotation.sub_field.Edit;
import xyz.erupt.core.exception.EruptFieldAnnotationException;
import xyz.erupt.core.exception.ExceptionAnsi;
import xyz.erupt.core.proxy.AnnotationProcess;
import xyz.erupt.core.proxy.AnnotationProxy;
import xyz.erupt.core.proxy.EruptFieldProxy;
import xyz.erupt.core.proxy.ProxyContext;
import xyz.erupt.core.util.CloneSupport;
import xyz.erupt.core.util.ReflectUtil;
import xyz.erupt.core.util.TypeUtil;

import java.lang.reflect.Field;

/**
 * @author YuePeng
 * date 2018-10-10.
 */
@Getter
@Setter
public class EruptFieldModel extends CloneSupport<EruptFieldModel> {

    private transient EruptField eruptField;

    private transient Field field;

    private transient AnnotationProxy<EruptField, Void> eruptFieldAnnotationProxy = new EruptFieldProxy();

    private transient boolean starting;

    // a field added at runtime (erupt-designer extend mode): its value lives in an extension column
    // of the model's table, not in the entity, so it is never read or written through the field
    private transient boolean extend;

    private String fieldName;

    private String fieldReturnName;

    private JsonObject eruptFieldJson;

    private transient String owner;

    private Object value;

    private Object componentValue;

    public static final String NUMBER = "number";

    public EruptFieldModel(Field field, boolean starting) {
        this.field = field;
        this.eruptField = field.getAnnotation(EruptField.class);
        this.fieldName = field.getName();
        this.starting = starting;
        // proxy first: an AUTO edit type is only known once the proxy has inferred it from the field
        this.eruptField = eruptFieldAnnotationProxy.newProxy(this.getEruptField());
        // Numeric type conversion
        if (TypeUtil.isNumberType(field.getType().getSimpleName())) {
            this.fieldReturnName = NUMBER;
        } else {
            this.fieldReturnName = field.getType().getSimpleName();
        }
        switch (this.getEruptField().edit().type()) {
            // For Tab-type views, data must be managed as a one-to-many relationship using a generic collection, so the generic type name is extracted and re-assigned to fieldReturnName
            case TAB_TREE:
            case TAB_TABLE_ADD:
            case MULTI_FORM:
            case TAB_TABLE_REFER:
            case CHECKBOX:
            case TRANSFER:
                try {
                    this.fieldReturnName = ReflectUtil.getFieldGenericName(field).get(0);
                } catch (Exception e) {
                    throw ExceptionAnsi.styleEruptFieldException(this, "Component modification field is incorrect");
                }
                break;
        }
        // Validate the correctness of the annotation
        EruptFieldAnnotationException.validateEruptFieldInfo(this);
        this.starting = false;
    }

    public EruptField getEruptField() {
        // a remote erupt's field (EruptModel.remote) has no reflected field; its annotation needs no proxy context
        if (null != field) ProxyContext.set(field, this.starting);
        return eruptField;
    }

    // The model this field model belongs to, for the user's field permissions (FieldPowerInvoke)
    public void owner(String eruptName) {
        this.owner = eruptName;
        if (eruptFieldAnnotationProxy instanceof EruptFieldProxy proxy) proxy.owner(eruptName, this.fieldName);
    }

    public void serializable() {
        this.eruptFieldJson = AnnotationProcess.annotationToJsonByReflect(this.getEruptField());
        // a form the user's field permissions hide the field from leaves its control out (the field is closed there too)
        JsonElement edit = this.eruptFieldJson.get(HideIn.EDIT);
        if (null == this.owner || null == edit || !edit.isJsonObject()) return;
        boolean add = FieldPowerHandler.Access.HIDDEN == FieldPowerInvoke.access(this.owner, this.fieldName, FieldPowerHandler.Scene.ADD),
                change = FieldPowerHandler.Access.HIDDEN == FieldPowerInvoke.access(this.owner, this.fieldName, FieldPowerHandler.Scene.EDIT);
        if (add || change) edit.getAsJsonObject().add(HideIn.KEY, GsonFactory.getGson().toJsonTree(new HideIn(add, change)));
        // and a form they require the field in says so, for the form to ask for it
        add = FieldPowerInvoke.required(this.owner, this.fieldName, FieldPowerHandler.Scene.ADD);
        change = FieldPowerInvoke.required(this.owner, this.fieldName, FieldPowerHandler.Scene.EDIT);
        if (add || change) edit.getAsJsonObject().add(HideIn.REQUIRE, GsonFactory.getGson().toJsonTree(new HideIn(add, change)));
    }

    // edit.hideIn of the field's JSON: the forms that leave the field out; edit.requireIn: the forms that require it
    public record HideIn(boolean add, boolean edit) {

        static final String EDIT = "edit", KEY = "hideIn", REQUIRE = "requireIn";

    }

}
