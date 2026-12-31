package xyz.erupt.upms.widget;

import jakarta.annotation.Resource;
import org.springframework.stereotype.Component;
import xyz.erupt.core.service.EruptCoreService;
import xyz.erupt.core.service.EruptService;
import xyz.erupt.core.view.TableQuery;
import xyz.erupt.core.widget.EruptWidget;
import xyz.erupt.linq.lambda.LambdaSee;
import xyz.erupt.upms.model.log.EruptOperateLog;

/**
 * The latest operations, for whoever may open the operation log.
 */
@Component
public class OperateLogWidget implements EruptWidget<Void> {

    private static final int ROWS = 8;

    private static final String API = LambdaSee.field(EruptOperateLog::getApiName), USER = LambdaSee.field(EruptOperateLog::getOperateUser),
            TIME = LambdaSee.field(EruptOperateLog::getCreateTime);

    @Resource
    private EruptService eruptService;

    @Override
    public String code() {
        return "upms.operate-log";
    }

    @Override
    public String name() {
        return "Operation Log";
    }

    @Override
    public Kind kind() {
        return Kind.LIST;
    }

    @Override
    public String desc() {
        return "home.widget.desc.operate-log";
    }

    @Override
    public String icon() {
        return "fa fa-pencil-square-o";
    }

    @Override
    public Size size() {
        return new Size(12, 5, 8, 3);
    }

    @Override
    public int sort() {
        return 41;
    }

    @Override
    public String menu() {
        return EruptOperateLog.class.getSimpleName();
    }

    // the first page of the operation log, newest first, as its own page lists it
    @Override
    public Object data() {
        TableQuery query = new TableQuery();
        query.setPageIndex(1);
        query.setPageSize(ROWS);
        return eruptService.getEruptData(EruptCoreService.getErupt(this.menu()), query, null).getList().stream()
                .map(it -> new Row(it.get(API), it.get(USER), it.get(TIME), "/build/table/" + this.menu())).toList();
    }

}
