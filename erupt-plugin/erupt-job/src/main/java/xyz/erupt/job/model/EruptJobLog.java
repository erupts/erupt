package xyz.erupt.job.model;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;
import xyz.erupt.annotation.Erupt;
import xyz.erupt.annotation.EruptField;
import xyz.erupt.annotation.EruptI18n;
import xyz.erupt.annotation.constant.AnnotationConst;
import xyz.erupt.annotation.sub_erupt.Power;
import xyz.erupt.annotation.sub_field.Edit;
import xyz.erupt.annotation.sub_field.EditType;
import xyz.erupt.annotation.sub_field.View;
import xyz.erupt.annotation.sub_field.ViewType;
import xyz.erupt.annotation.sub_field.sub_edit.BoolType;
import xyz.erupt.annotation.sub_field.sub_edit.ChoiceType;
import xyz.erupt.annotation.sub_field.sub_edit.Search;
import xyz.erupt.jpa.model.BaseModel;
import xyz.erupt.toolkit.handler.SqlChoiceFetchHandler;

import java.util.Date;

/**
 * @author YuePeng
 * date 2019-12-26
 */
@EruptI18n
@Erupt(
        orderBy = "startTime desc",
        name = "Job Log",
        power = @Power(export = true, add = false, edit = false, viewDetails = false)
)
@Entity
@Table(name = "e_job_log")
@Getter
@Setter
public class EruptJobLog extends BaseModel {

    @EruptField(
            views = @View(title = "Job Name", type = ViewType.TEXT),
            edit = @Edit(title = "Job Name", search = @Search, type = EditType.CHOICE,
                    choiceType = @ChoiceType(fetchHandler = SqlChoiceFetchHandler.class, fetchHandlerParams = "select id, name from e_job"))
    )
    private Long jobId;

    @Column(length = AnnotationConst.REMARK_LENGTH)
    @EruptField(
            views = @View(title = "Job Params", type = ViewType.TEXT),
            edit = @Edit(title = "Job Params", type = EditType.CODE_EDITOR)
    )
    private String handlerParam;

    @EruptField(
            views = @View(title = "Job Status"),
            edit = @Edit(title = "Job Status", boolType = @BoolType(trueText = "Success", falseText = "Failure"), search = @Search)
    )
    private Boolean status;

    @EruptField(
            views = @View(title = "Start Time", type = ViewType.DATE_TIME),
            edit = @Edit(title = "Exec Duration", search = @Search)
    )
    private Date startTime;

    @EruptField(
            views = @View(title = "End Time", type = ViewType.DATE_TIME)
    )
    private Date endTime;

    @Column(length = AnnotationConst.REMARK_LENGTH)
    @EruptField(
            views = @View(title = "Exec Result"),
            edit = @Edit(title = "Exec Result")
    )
    private String resultInfo;

    @Column(length = AnnotationConst.CONFIG_LENGTH)
    @EruptField(
            views = @View(title = "Error Info", type = ViewType.HTML, sortable = true),
            edit = @Edit(title = "Error Info")
    )
    private String errorInfo;

}
