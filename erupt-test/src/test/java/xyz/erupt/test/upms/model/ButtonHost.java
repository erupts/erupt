package xyz.erupt.test.upms.model;

import lombok.Getter;
import lombok.Setter;
import xyz.erupt.annotation.Erupt;
import xyz.erupt.annotation.EruptField;
import xyz.erupt.annotation.EruptScope;
import xyz.erupt.annotation.sub_erupt.RowOperation;
import xyz.erupt.annotation.sub_field.Edit;
import xyz.erupt.annotation.sub_field.EditType;
import xyz.erupt.job.model.EruptJob;

/**
 * Opens {@link ButtonForm} as a row operation and refers to a job, whose form is not part of this one.
 */
@EruptScope(ButtonScope.class)
@Erupt(name = "Button Host", rowOperation = @RowOperation(code = "run", title = "Run", eruptClass = ButtonForm.class))
@Getter
@Setter
public class ButtonHost {

    @EruptField
    private Long id;

    @EruptField(edit = @Edit(title = "Job", type = EditType.REFERENCE_TABLE))
    private EruptJob job;

}
