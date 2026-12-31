package xyz.erupt.job.widget;

import jakarta.annotation.Resource;
import org.springframework.stereotype.Component;
import xyz.erupt.core.service.EruptCoreService;
import xyz.erupt.core.service.EruptService;
import xyz.erupt.core.view.TableQuery;
import xyz.erupt.core.widget.EruptWidget;
import xyz.erupt.job.model.EruptJob;

import java.util.List;

/**
 * How many jobs are configured, for whoever may open the job page.
 */
@Component
public class JobsWidget implements EruptWidget<Void> {

    @Resource
    private EruptService eruptService;

    @Override
    public String code() {
        return "job.count";
    }

    @Override
    public String name() {
        return "Jobs";
    }

    @Override
    public String desc() {
        return "home.widget.desc.job-count";
    }

    @Override
    public String icon() {
        return "fa fa-clock-o";
    }

    @Override
    public Kind kind() {
        return Kind.STAT;
    }

    @Override
    public int sort() {
        return 71;
    }

    @Override
    public String menu() {
        return EruptJob.class.getSimpleName();
    }

    // the total of the job page
    @Override
    public Object data() {
        TableQuery query = new TableQuery();
        query.setPageIndex(1);
        query.setPageSize(1);
        return List.of(new Stat(null, eruptService.getEruptData(EruptCoreService.getErupt(this.menu()), query, null).getTotal()));
    }

}
