package xyz.erupt.feedback.model;

import xyz.erupt.annotation.fun.DataProxy;
import xyz.erupt.feedback.service.EruptFeedbackService;
import xyz.erupt.linq.lambda.LambdaSee;

import java.util.Collection;
import java.util.Map;

public class EruptFeedbackDataProxy implements DataProxy<EruptFeedback> {

    // each row links back to its page, which frames the elements of the feedback named in the link
    @Override
    public void afterFetch(Collection<Map<String, Object>> list) {
        String route = LambdaSee.field(EruptFeedback::getRoute), locate = LambdaSee.field(EruptFeedback::getLocate),
                id = LambdaSee.field(EruptFeedback::getId), record = LambdaSee.field(EruptFeedback::getRecordId);
        for (Map<String, Object> row : list) {
            Object page = row.get(route);
            if (null != page) {
                row.put(locate, EruptFeedbackService.locateLink(page.toString(), row.get(id), row.get(record)));
            }
        }
    }

}
