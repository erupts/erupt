package xyz.erupt.test.model.erupt;

import jakarta.persistence.Entity;
import lombok.Getter;
import lombok.Setter;
import xyz.erupt.annotation.Erupt;
import xyz.erupt.annotation.EruptField;
import xyz.erupt.annotation.sub_field.Edit;
import xyz.erupt.annotation.sub_field.EditType;
import xyz.erupt.annotation.sub_field.Readonly;
import xyz.erupt.annotation.sub_field.View;
import xyz.erupt.annotation.sub_field.sub_edit.ChoiceType;
import xyz.erupt.annotation.sub_field.sub_edit.VL;
import xyz.erupt.jpa.model.BaseModel;

import java.util.Date;

/**
 * Columns of several kinds and none searchable, for saved views and their layouts; {@code secret}
 * has no column and must stay out of a layout's reach, and {@code code} is shown but read-only,
 * so no view layout may write it.
 */
@Getter
@Setter
@Entity
@Erupt(name = "View Layout", authVerify = false)
public class ViewLayoutModel extends BaseModel {

    @EruptField(views = @View(title = "Name"), edit = @Edit(title = "Name"))
    private String name;

    @EruptField(views = @View(title = "Amount"), edit = @Edit(title = "Amount"))
    private Integer amount;

    @EruptField(views = @View(title = "Day"), edit = @Edit(title = "Day"))
    private Date day;

    @EruptField(views = @View(title = "Active"), edit = @Edit(title = "Active"))
    private Boolean active;

    @EruptField(views = @View(title = "Status"), edit = @Edit(title = "Status", type = EditType.CHOICE,
            choiceType = @ChoiceType(vl = {@VL(value = "A", label = "A"), @VL(value = "B", label = "B"), @VL(value = "C", label = "C")})))
    private String status;

    @EruptField(views = @View(title = "Code"), edit = @Edit(title = "Code", readonly = @Readonly))
    private String code;

    @EruptField(edit = @Edit(title = "Secret"))
    private String secret;

}
