package xyz.erupt.feedback.model;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;
import org.hibernate.annotations.ColumnDefault;
import org.hibernate.annotations.NotFound;
import org.hibernate.annotations.NotFoundAction;
import org.hibernate.annotations.TenantId;
import xyz.erupt.annotation.Erupt;
import xyz.erupt.annotation.EruptField;
import xyz.erupt.annotation.EruptI18n;
import xyz.erupt.annotation.config.QueryExpression;
import xyz.erupt.annotation.constant.AnnotationConst;
import xyz.erupt.annotation.sub_erupt.Power;
import xyz.erupt.annotation.sub_field.Edit;
import xyz.erupt.annotation.sub_field.EditType;
import xyz.erupt.annotation.sub_field.Readonly;
import xyz.erupt.annotation.sub_field.View;
import xyz.erupt.annotation.sub_field.ViewType;
import xyz.erupt.annotation.sub_field.sub_edit.ChoiceType;
import xyz.erupt.annotation.sub_field.sub_edit.Search;
import xyz.erupt.feedback.constant.FeedbackKind;
import xyz.erupt.feedback.constant.FeedbackStatus;
import xyz.erupt.upms.helper.HyperModelCreatorOnlyVo;
import xyz.erupt.upms.helper.UpmsTenant;
import xyz.erupt.upms.model.EruptUserVo;

import java.util.List;

/**
 * Feedback on the admin UI itself: what someone found wrong, with the elements they pointed at.
 * Written from the page (EruptFeedbackController), handled here: status, assignee, reply.
 */
@EruptI18n
@Erupt(
        name = "Feedback",
        orderBy = "createTime desc",
        dataProxy = EruptFeedbackDataProxy.class,
        power = @Power(add = false, export = true)
)
@Entity
@Table(name = "e_feedback", indexes = @Index(columnList = "eruptName"))
@Getter
@Setter
public class EruptFeedback extends HyperModelCreatorOnlyVo {

    // the writer's tenant, so a tenant reads its own feedback only
    @TenantId
    @ColumnDefault("'" + UpmsTenant.PLATFORM + "'")
    @Column(length = AnnotationConst.CODE_LENGTH, nullable = false)
    private String tenantId;

    @Enumerated(EnumType.STRING)
    @Column(length = 20)
    @EruptField(
            views = @View(title = "feedback.kind", width = "90px"),
            edit = @Edit(title = "feedback.kind", type = EditType.CHOICE, notNull = true, search = @Search,
                    readonly = @Readonly, choiceType = @ChoiceType(fetchHandler = FeedbackKind.H.class))
    )
    private FeedbackKind kind;

    @Column(length = 4000)
    @EruptField(
            views = @View(title = "feedback.content"),
            edit = @Edit(title = "feedback.content", type = EditType.TEXTAREA, notNull = true, readonly = @Readonly,
                    search = @Search(operator = QueryExpression.LIKE))
    )
    private String content;

    @Enumerated(EnumType.STRING)
    @Column(length = 20)
    @EruptField(
            views = @View(title = "feedback.status", width = "90px"),
            edit = @Edit(title = "feedback.status", type = EditType.CHOICE, notNull = true, search = @Search,
                    choiceType = @ChoiceType(fetchHandler = FeedbackStatus.H.class))
    )
    private FeedbackStatus status = FeedbackStatus.OPEN;

    @ManyToOne
    @JoinColumn(foreignKey = @ForeignKey(ConstraintMode.NO_CONSTRAINT))
    @NotFound(action = NotFoundAction.IGNORE)
    @EruptField(
            views = @View(title = "feedback.assignee", column = "name", width = "100px"),
            edit = @Edit(title = "feedback.assignee", type = EditType.REFERENCE_TABLE, search = @Search)
    )
    private EruptUserVo assignee;

    @Column(length = 4000)
    @EruptField(
            views = @View(title = "feedback.reply", show = false),
            edit = @Edit(title = "feedback.reply", type = EditType.TEXTAREA)
    )
    private String reply;

    // the model of the page, to filter by
    @Column(length = 100)
    @EruptField(
            views = @View(title = "feedback.erupt", width = "140px"),
            edit = @Edit(title = "feedback.erupt", readonly = @Readonly, search = @Search)
    )
    private String eruptName;

    // the hash route of the page, "#/build/table/EruptUser"
    // read with each row (not shown) for its locate link
    @Column(length = 500)
    @EruptField(
            views = @View(title = "feedback.route", show = false),
            edit = @Edit(title = "feedback.route", readonly = @Readonly)
    )
    private String route;

    // the record open in the edit dialog, when the feedback was written there
    @Column(length = 100)
    @EruptField(
            views = @View(title = "feedback.record", show = false),
            edit = @Edit(title = "feedback.record", readonly = @Readonly)
    )
    private String recordId;

    // browser and screen size
    @Column(length = 500)
    @EruptField(
            edit = @Edit(title = "feedback.client", readonly = @Readonly)
    )
    private String client;

    // a link back to the page, its elements framed: filled per row by the data proxy
    @Transient
    @EruptField(
            views = @View(title = "feedback.locate", type = ViewType.LINK, width = "70px")
    )
    private String locate;

    @OneToMany(cascade = CascadeType.ALL, orphanRemoval = true, fetch = FetchType.EAGER)
    @JoinColumn(name = "feedback_id")
    @OrderBy("sort")
    @EruptField(
            edit = @Edit(title = "feedback.targets", type = EditType.TAB_TABLE_ADD, readonly = @Readonly)
    )
    private List<EruptFeedbackTarget> targets;

}
