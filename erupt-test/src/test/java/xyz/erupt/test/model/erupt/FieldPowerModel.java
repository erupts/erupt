package xyz.erupt.test.model.erupt;

import jakarta.persistence.Entity;
import lombok.Getter;
import lombok.Setter;
import xyz.erupt.annotation.Erupt;
import xyz.erupt.annotation.EruptField;
import xyz.erupt.annotation.sub_field.Edit;
import xyz.erupt.annotation.sub_field.View;
import xyz.erupt.annotation.sub_field.sub_edit.Search;
import xyz.erupt.jpa.model.BaseModel;

/**
 * A product with a cost a role may hide or lock (see FieldPowerTest).
 */
@Getter
@Setter
@Entity
@Erupt(name = "Field Power", authVerify = false)
public class FieldPowerModel extends BaseModel {

    @EruptField(
            views = @View(title = "Name", sortable = true),
            edit = @Edit(title = "Name", search = @Search)
    )
    private String name;

    @EruptField(
            views = @View(title = "Cost", sortable = true),
            edit = @Edit(title = "Cost", search = @Search)
    )
    private Integer cost;

}
