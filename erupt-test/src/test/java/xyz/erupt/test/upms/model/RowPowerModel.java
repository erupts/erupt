package xyz.erupt.test.upms.model;

import jakarta.persistence.Entity;
import jakarta.persistence.ManyToOne;
import lombok.Getter;
import lombok.Setter;
import xyz.erupt.annotation.Erupt;
import xyz.erupt.annotation.EruptField;
import xyz.erupt.annotation.sub_field.Edit;
import xyz.erupt.annotation.sub_field.EditType;
import xyz.erupt.annotation.sub_field.View;
import xyz.erupt.jpa.model.BaseModel;
import xyz.erupt.upms.model.EruptOrg;
import xyz.erupt.upms.model.EruptUserVo;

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

    // an owner field need not be shown
    @ManyToOne
    private EruptOrg org;

}
