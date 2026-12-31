package xyz.erupt.test.upms.model;

import jakarta.persistence.Entity;
import lombok.Getter;
import lombok.Setter;
import xyz.erupt.annotation.Erupt;
import xyz.erupt.annotation.EruptField;
import xyz.erupt.annotation.config.QueryExpression;
import xyz.erupt.annotation.sub_field.Edit;
import xyz.erupt.annotation.sub_field.EditType;
import xyz.erupt.annotation.sub_field.View;
import xyz.erupt.annotation.sub_field.sub_edit.ChoiceType;
import xyz.erupt.annotation.sub_field.sub_edit.Search;
import xyz.erupt.annotation.sub_field.sub_edit.VL;
import xyz.erupt.jpa.model.BaseModel;

import java.util.Date;

/**
 * An order a business data tile counts, adds up and lists (see WidgetTest).
 */
@Getter
@Setter
@Entity
@Erupt(name = "Widget Order", orderBy = "id desc")
public class WidgetModel extends BaseModel {

    @EruptField(
            views = @View(title = "Buyer"),
            edit = @Edit(title = "Buyer", search = @Search(operator = QueryExpression.EQ))
    )
    private String buyer;

    @EruptField(
            views = @View(title = "Amount", statistic = View.Statistic.SUM),
            edit = @Edit(title = "Amount", search = @Search)
    )
    private Integer amount;

    @EruptField(
            views = @View(title = "Stage"),
            edit = @Edit(title = "Stage", search = @Search, type = EditType.CHOICE,
                    choiceType = @ChoiceType(vl = {@VL(value = "open", label = "Open", color = "#f00"), @VL(value = "closed", label = "Closed")}))
    )
    private String stage;

    @EruptField(
            views = @View(title = "Paid"),
            edit = @Edit(title = "Paid")
    )
    private Boolean paid;

    @EruptField(
            views = @View(title = "Ordered"),
            edit = @Edit(title = "Ordered", search = @Search)
    )
    private Date ordered;

}
