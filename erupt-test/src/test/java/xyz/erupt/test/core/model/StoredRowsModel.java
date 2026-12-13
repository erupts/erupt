package xyz.erupt.test.core.model;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;
import xyz.erupt.annotation.Erupt;
import xyz.erupt.annotation.EruptField;
import xyz.erupt.annotation.sub_field.Edit;
import xyz.erupt.annotation.sub_field.EditType;
import xyz.erupt.annotation.sub_field.View;
import xyz.erupt.jpa.model.BaseModel;

import java.util.Set;

/**
 * A record that owns its sub-table's rows: one the form leaves out is deleted (see StoredRowsTest).
 */
@Getter
@Setter
@Entity
@Table(name = "t_stored_rows")
@Erupt(name = "Stored Rows", authVerify = false)
public class StoredRowsModel extends BaseModel {

    @EruptField(
            views = @View(title = "Name"),
            edit = @Edit(title = "Name")
    )
    private String name;

    @OneToMany(cascade = CascadeType.ALL, orphanRemoval = true, fetch = FetchType.EAGER)
    @JoinColumn(name = "stored_rows_id")
    @EruptField(
            edit = @Edit(title = "Items", type = EditType.TAB_TABLE_ADD)
    )
    private Set<StoredRowsItem> items;

}
