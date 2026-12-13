package xyz.erupt.test.upms.model;

import jakarta.persistence.ElementCollection;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.ManyToOne;
import lombok.Getter;
import lombok.Setter;
import xyz.erupt.annotation.Erupt;
import xyz.erupt.annotation.EruptField;
import xyz.erupt.annotation.sub_field.Edit;
import xyz.erupt.annotation.sub_field.EditType;
import xyz.erupt.annotation.sub_field.View;
import xyz.erupt.annotation.sub_field.sub_edit.ChoiceType;
import xyz.erupt.annotation.sub_field.sub_edit.VL;
import xyz.erupt.jpa.model.BaseModel;
import xyz.erupt.upms.model.EruptOrg;
import xyz.erupt.upms.model.EruptUserVo;

import java.util.Map;

/**
 * A customer with a salesperson and an organization a role may scope its rows by (see RowPowerTest).
 */
@Getter
@Setter
@Entity
@Erupt(name = "Row Power", authVerify = false)
public class RowPowerModel extends BaseModel {

    @EruptField(
            views = @View(title = "Name", sortable = true),
            edit = @Edit(title = "Name")
    )
    private String name;

    @ManyToOne
    @EruptField(
            views = @View(title = "Owner", column = "name"),
            edit = @Edit(title = "Owner", type = EditType.REFERENCE_TABLE)
    )
    private EruptUserVo owner;

    @EruptField(
            views = @View(title = "Kind"),
            edit = @Edit(title = "Kind", type = EditType.CHOICE, choiceType = @ChoiceType(vl = {@VL(value = "open", label = "Open"), @VL(value = "closed", label = "Closed")}))
    )
    private String kind;

    // an owner field need not be shown
    @ManyToOne
    private EruptOrg org;

    // values kept as rows of their own, the way a rule keeps what it asks of a field
    @ElementCollection(fetch = FetchType.EAGER)
    private Map<Integer, String> asked;

}
