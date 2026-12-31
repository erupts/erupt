package xyz.erupt.test.upms.model;

import lombok.Getter;
import lombok.Setter;
import xyz.erupt.annotation.Erupt;
import xyz.erupt.annotation.EruptField;
import xyz.erupt.annotation.sub_field.Edit;
import xyz.erupt.annotation.sub_field.EditType;
import xyz.erupt.annotation.sub_field.sub_edit.ButtonType;

/**
 * The scope of {@link ButtonHost}, with a button of its own.
 */
@Erupt(name = "Button Scope")
@Getter
@Setter
public class ButtonScope {

    @EruptField
    private Long id;

    @EruptField(edit = @Edit(title = "Run", type = EditType.BUTTON, buttonType = @ButtonType(handler = ButtonForm.Handler.class)))
    private String run;

}
