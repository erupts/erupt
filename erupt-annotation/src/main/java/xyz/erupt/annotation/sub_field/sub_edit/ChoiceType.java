package xyz.erupt.annotation.sub_field.sub_edit;

import org.intellij.lang.annotations.Language;
import xyz.erupt.annotation.config.Comment;
import xyz.erupt.annotation.fun.ChoiceFetchHandler;

import java.beans.Transient;

/**
 * @author YuePeng
 * date 2018-10-09.
 */
public @interface ChoiceType {

    // before a dependField's name: the field is one of the form a sub-table's row sits in, not of the row
    String PARENT = "$parent.";

    Type type() default Type.SELECT;

    @Transient
    @Comment("Manually configured dropdown list")
    VL[] vl() default {};

    @Transient
    @Comment("Accessible by the fetchHandler interface")
    String[] fetchHandlerParams() default {};

    @Comment("Dynamically fetched dropdown list")
    Class<? extends ChoiceFetchHandler>[] fetchHandler() default {};

    //Linkage capability
    @Comment("Linkage capability; dependent field name, PARENT before it for a field of the form a sub-table's row sits in")
    @Language(value = "java", prefix = "Object get() { ", suffix = ";}")
    String dependField() default "";

    @Comment("Refuse an add or edit whose value is not one of the options (erupt.choice-validate, on by default); turn off for a field that legitimately stores values outside them")
    boolean validate() default true;

    enum Type {
        @Comment("Dropdown selection")
        SELECT,
        @Comment("Radio button")
        RADIO,
    }
}