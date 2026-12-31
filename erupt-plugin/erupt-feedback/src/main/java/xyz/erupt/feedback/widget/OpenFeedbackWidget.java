package xyz.erupt.feedback.widget;

import jakarta.annotation.Resource;
import org.springframework.stereotype.Component;
import xyz.erupt.annotation.config.QueryExpression;
import xyz.erupt.annotation.query.Condition;
import xyz.erupt.core.service.EruptCoreService;
import xyz.erupt.core.service.EruptService;
import xyz.erupt.core.view.TableQuery;
import xyz.erupt.core.widget.EruptWidget;
import xyz.erupt.feedback.constant.FeedbackStatus;
import xyz.erupt.feedback.model.EruptFeedback;
import xyz.erupt.linq.lambda.LambdaSee;

import java.util.List;

/**
 * How many feedbacks nobody has taken up yet, for whoever may open the feedback page.
 */
@Component
public class OpenFeedbackWidget implements EruptWidget<Void> {

    private static final String STATUS = LambdaSee.field(EruptFeedback::getStatus);

    @Resource
    private EruptService eruptService;

    @Override
    public String code() {
        return "feedback.open";
    }

    @Override
    public String name() {
        return "Open Feedback";
    }

    @Override
    public String desc() {
        return "home.widget.desc.feedback-open";
    }

    @Override
    public String icon() {
        return "fa fa-commenting-o";
    }

    @Override
    public Kind kind() {
        return Kind.STAT;
    }

    @Override
    public int sort() {
        return 90;
    }

    @Override
    public String menu() {
        return EruptFeedback.class.getSimpleName();
    }

    // the total of the feedback page searched for the open ones
    @Override
    public Object data() {
        TableQuery query = new TableQuery();
        query.setPageIndex(1);
        query.setPageSize(1);
        query.setCondition(List.of(new Condition(STATUS, FeedbackStatus.OPEN.name(), QueryExpression.EQ)));
        return List.of(new Stat(null, eruptService.getEruptData(EruptCoreService.getErupt(this.menu()), query, null).getTotal()));
    }

}
