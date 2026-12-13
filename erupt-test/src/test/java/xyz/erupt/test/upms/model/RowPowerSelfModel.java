package xyz.erupt.test.upms.model;

import jakarta.persistence.Entity;
import lombok.Getter;
import lombok.Setter;
import xyz.erupt.annotation.Erupt;
import xyz.erupt.annotation.EruptField;
import xyz.erupt.annotation.sub_field.Edit;
import xyz.erupt.annotation.sub_field.View;
import xyz.erupt.upms.looker.LookerSelf;

/**
 * A note only its creator reaches, unless a role says otherwise (see RowPowerTest).
 */
@Getter
@Setter
@Entity
@Erupt(name = "Row Power Self", authVerify = false)
public class RowPowerSelfModel extends LookerSelf {

    @EruptField(
            views = @View(title = "Name", sortable = true),
            edit = @Edit(title = "Name")
    )
    private String name;

}
