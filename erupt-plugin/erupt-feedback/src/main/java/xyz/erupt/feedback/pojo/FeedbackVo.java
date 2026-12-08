package xyz.erupt.feedback.pojo;

import lombok.Getter;
import lombok.Setter;
import xyz.erupt.feedback.constant.FeedbackKind;
import xyz.erupt.feedback.constant.FeedbackStatus;
import xyz.erupt.feedback.model.EruptFeedback;
import xyz.erupt.upms.model.EruptUserVo;

import java.util.Date;
import java.util.List;
import java.util.Optional;

// a feedback as the page shows it back: the same shape it was sent in, with how it was handled
@Getter
@Setter
public class FeedbackVo {

    private Long id;

    private FeedbackKind kind;

    private FeedbackStatus status;

    private String content;

    private String reply;

    private String assignee;

    private String route;

    private String recordId;

    private Date createTime;

    private List<FeedbackInput.Target> targets;

    public static FeedbackVo of(EruptFeedback feedback) {
        FeedbackVo vo = new FeedbackVo();
        vo.setId(feedback.getId());
        vo.setKind(feedback.getKind());
        vo.setStatus(feedback.getStatus());
        vo.setContent(feedback.getContent());
        vo.setReply(feedback.getReply());
        vo.setAssignee(Optional.ofNullable(feedback.getAssignee()).map(EruptUserVo::getName).orElse(null));
        vo.setRoute(feedback.getRoute());
        vo.setRecordId(feedback.getRecordId());
        vo.setCreateTime(feedback.getCreateTime());
        vo.setTargets(feedback.getTargets().stream().map(t -> {
            FeedbackInput.Target target = new FeedbackInput.Target();
            target.setLabel(t.getLabel());
            target.setSelector(t.getSelector());
            FeedbackInput.Context context = new FeedbackInput.Context();
            context.setErupt(t.getEruptName());
            context.setField(t.getFieldName());
            context.setFieldTitle(t.getFieldTitle());
            context.setView(t.getView());
            context.setDepth(t.getDepth());
            context.setTrail(t.getTrail());
            target.setContext(context);
            if (null != t.getAtX()) {
                FeedbackInput.At at = new FeedbackInput.At();
                at.setX(t.getAtX());
                at.setY(t.getAtY());
                target.setAt(at);
            }
            return target;
        }).toList());
        return vo;
    }

}
