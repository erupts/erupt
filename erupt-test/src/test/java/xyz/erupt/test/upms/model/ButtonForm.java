package xyz.erupt.test.upms.model;

import lombok.Getter;
import lombok.Setter;
import xyz.erupt.annotation.Erupt;
import xyz.erupt.annotation.EruptField;
import xyz.erupt.annotation.fun.EruptButtonHandler;
import xyz.erupt.annotation.sub_field.Edit;
import xyz.erupt.annotation.sub_field.EditType;
import xyz.erupt.annotation.sub_field.sub_edit.ButtonType;
import org.springframework.stereotype.Component;

/**
 * The form of a row operation, with a button of its own; no menu ever names it.
 */
@Erupt(name = "Button Form")
@Getter
@Setter
public class ButtonForm {

    @EruptField
    private Long id;

    @EruptField(edit = @Edit(title = "Run", type = EditType.BUTTON, buttonType = @ButtonType(handler = Handler.class)))
    private String run;

    @Component
    public static class Handler implements EruptButtonHandler<Object> {
        @Override
        public String click(Object form, String[] params) {
            return "ran";
        }
    }

}
