package xyz.erupt.test.core.model;

import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;
import xyz.erupt.annotation.Erupt;
import xyz.erupt.annotation.EruptField;
import xyz.erupt.annotation.sub_field.Edit;
import xyz.erupt.annotation.sub_field.View;
import xyz.erupt.jpa.model.BaseModel;

/**
 * A row of {@link StoredRowsModel}'s sub-table.
 */
@Getter
@Setter
@Entity
@Table(name = "t_stored_rows_item")
@Erupt(name = "Stored Rows Item", authVerify = false)
public class StoredRowsItem extends BaseModel {

    @EruptField(
            views = @View(title = "Name"),
            edit = @Edit(title = "Name")
    )
    private String name;

    @EruptField(
            views = @View(title = "Amount"),
            edit = @Edit(title = "Amount")
    )
    private Integer amount;

}
