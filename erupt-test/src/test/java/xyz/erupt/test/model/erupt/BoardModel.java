package xyz.erupt.test.model.erupt;

import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;
import xyz.erupt.annotation.Erupt;
import xyz.erupt.annotation.EruptField;
import xyz.erupt.annotation.Vis;
import xyz.erupt.annotation.sub_field.Edit;
import xyz.erupt.annotation.sub_field.View;
import xyz.erupt.annotation.vis.BoardView;
import xyz.erupt.jpa.model.BaseModel;

/**
 * Boards grouped by an enum, a number and a text.
 */
@Getter
@Setter
@Entity
@Table(name = "e_test_board")
@Erupt(name = "Board", authVerify = false, vis = {
        @Vis(code = BoardModel.BY_STAGE, title = "By Stage", type = Vis.Type.BOARD, boardView = @BoardView(groupField = "stage", swimlaneField = "priority")),
        @Vis(code = BoardModel.BY_LABEL, title = "By Label", type = Vis.Type.BOARD, boardView = @BoardView(groupField = "label", swimlaneField = "points"))
})
public class BoardModel extends BaseModel {

    public static final String BY_STAGE = "stage", BY_LABEL = "label";

    @Enumerated(EnumType.STRING)
    @EruptField(views = @View(title = "Stage"), edit = @Edit(title = "Stage"))
    private Stage stage;

    @EruptField(views = @View(title = "Priority"), edit = @Edit(title = "Priority"))
    private Integer priority;

    @EruptField(views = @View(title = "Label"), edit = @Edit(title = "Label"))
    private String label;

    @EruptField(views = @View(title = "Points"), edit = @Edit(title = "Points"))
    private Long points;

    public enum Stage {
        TODO, DONE
    }

}
