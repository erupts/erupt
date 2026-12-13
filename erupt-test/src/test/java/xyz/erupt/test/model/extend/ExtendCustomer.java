package xyz.erupt.test.model.extend;

import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;
import xyz.erupt.annotation.Erupt;
import xyz.erupt.annotation.EruptExtensible;
import xyz.erupt.annotation.EruptField;
import xyz.erupt.annotation.sub_field.Edit;
import xyz.erupt.annotation.sub_field.View;
import xyz.erupt.annotation.sub_field.sub_edit.Search;
import xyz.erupt.jpa.model.BaseModel;

// a code model administrators may add fields to (ExtendFieldsTest)
@Getter
@Setter
@Entity
@Table(name = "t_extend_customer")
@Erupt(name = "Extend Customer")
@EruptExtensible
public class ExtendCustomer extends BaseModel {

    @EruptField(views = @View(title = "Name"), edit = @Edit(title = "Name", notNull = true, search = @Search))
    private String name;

}
