package xyz.erupt.feedback.model;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;
import xyz.erupt.annotation.Erupt;
import xyz.erupt.annotation.EruptField;
import xyz.erupt.annotation.EruptI18n;
import xyz.erupt.annotation.sub_field.Edit;
import xyz.erupt.annotation.sub_field.EditType;
import xyz.erupt.annotation.sub_field.View;
import xyz.erupt.annotation.sub_field.sub_edit.ChoiceType;
import xyz.erupt.feedback.constant.FeedbackView;
import xyz.erupt.jpa.model.BaseModel;

/**
 * One element a feedback points at, kept as erupt sees it (model, field, view, panel of the edit
 * dialog) besides a CSS path: the context finds the element again after the page changes, the
 * path does not.
 */
@EruptI18n
@Erupt(name = "Feedback Target")
@Entity
@Table(name = "e_feedback_target")
@Getter
@Setter
public class EruptFeedbackTarget extends BaseModel {

    // the number on the element's frame
    @EruptField(views = @View(title = "#", width = "50px"), edit = @Edit(title = "#", show = false))
    private Integer sort;

    @Column(length = 200)
    @EruptField(views = @View(title = "feedback.label"), edit = @Edit(title = "feedback.label"))
    private String label;

    // the model of the element; a cell of a sub table is "Parent.field"
    @Column(length = 200)
    @EruptField(views = @View(title = "feedback.erupt"), edit = @Edit(title = "feedback.erupt"))
    private String eruptName;

    @Column(length = 100)
    @EruptField(views = @View(title = "feedback.field"), edit = @Edit(title = "feedback.field"))
    private String fieldName;

    @Column(length = 200)
    @EruptField(views = @View(title = "feedback.field_title"), edit = @Edit(title = "feedback.field_title"))
    private String fieldTitle;

    @Enumerated(EnumType.STRING)
    @Column(length = 20)
    @EruptField(views = @View(title = "feedback.view"),
            edit = @Edit(title = "feedback.view", type = EditType.CHOICE, choiceType = @ChoiceType(fetchHandler = FeedbackView.H.class)))
    private FeedbackView view;

    // the panel of the edit dialog: 0 the record form, n the n-th sub row open beside it
    @EruptField(views = @View(title = "feedback.depth"), edit = @Edit(title = "feedback.depth"))
    private Integer depth;

    // the records the panel sits in, "O-1 › Lines L1"
    @Column(length = 500)
    @EruptField(views = @View(title = "feedback.trail"), edit = @Edit(title = "feedback.trail"))
    private String trail;

    @Column(length = 2000)
    @EruptField(views = @View(title = "feedback.selector", show = false), edit = @Edit(title = "feedback.selector", type = EditType.TEXTAREA))
    private String selector;

    // where in the element the pointer was, as a share of its size
    private Double atX;

    private Double atY;

}
