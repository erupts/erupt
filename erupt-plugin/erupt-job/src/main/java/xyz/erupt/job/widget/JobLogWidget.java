package xyz.erupt.job.widget;

import jakarta.annotation.Resource;
import org.springframework.stereotype.Component;
import xyz.erupt.core.i18n.I18nTranslate;
import xyz.erupt.core.service.EruptCoreService;
import xyz.erupt.core.service.EruptService;
import xyz.erupt.core.util.EruptUtil;
import xyz.erupt.core.view.EruptModel;
import xyz.erupt.core.view.TableQuery;
import xyz.erupt.core.widget.EruptWidget;
import xyz.erupt.job.model.EruptJobLog;
import xyz.erupt.linq.lambda.LambdaSee;

import java.util.Map;

/**
 * The latest job runs and how they ended, for whoever may open the job log.
 */
@Component
public class JobLogWidget implements EruptWidget<Void> {

    private static final int ROWS = 8;

    private static final String JOB = LambdaSee.field(EruptJobLog::getJobId), STATUS = LambdaSee.field(EruptJobLog::getStatus),
            TIME = LambdaSee.field(EruptJobLog::getStartTime);

    @Resource
    private EruptService eruptService;

    @Override
    public String code() {
        return "job.recent";
    }

    @Override
    public String name() {
        return "Job Log";
    }

    @Override
    public Kind kind() {
        return Kind.LIST;
    }

    @Override
    public String desc() {
        return "home.widget.desc.job-recent";
    }

    @Override
    public String icon() {
        return "fa fa-tasks";
    }

    @Override
    public Size size() {
        return new Size(12, 5, 8, 3);
    }

    @Override
    public int sort() {
        return 70;
    }

    @Override
    public String menu() {
        return EruptJobLog.class.getSimpleName();
    }

    // the first page of the job log, newest first; a row keeps the job's id, which its page names by the column's choices.
    // A role may hide a column or mask it: the value is null or not what the column holds then, and goes out as it is
    @Override
    public Object data() {
        TableQuery query = new TableQuery();
        query.setPageIndex(1);
        query.setPageSize(ROWS);
        EruptModel erupt = EruptCoreService.getErupt(this.menu());
        Map<String, String> jobs = EruptUtil.getChoiceMap(erupt, erupt.getEruptFieldMap().get(JOB));
        return eruptService.getEruptData(erupt, query, null).getList().stream()
                .map(it -> {
                    // a job deleted since is known by its id alone
                    Object job = it.get(JOB), name = jobs.get(String.valueOf(job)), status = it.get(STATUS);
                    return new Row(null == name ? job : name, status instanceof Boolean ok ? I18nTranslate.$translate(ok ? "Success" : "Failure") : status,
                            it.get(TIME), "/build/table/" + this.menu());
                }).toList();
    }

}
