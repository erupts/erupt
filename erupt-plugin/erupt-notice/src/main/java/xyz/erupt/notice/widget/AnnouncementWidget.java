package xyz.erupt.notice.widget;

import jakarta.annotation.Resource;
import org.springframework.stereotype.Component;
import xyz.erupt.annotation.config.QueryExpression;
import xyz.erupt.annotation.query.Condition;
import xyz.erupt.core.service.EruptCoreService;
import xyz.erupt.core.service.EruptService;
import xyz.erupt.core.view.TableQuery;
import xyz.erupt.core.widget.EruptWidget;
import xyz.erupt.linq.lambda.LambdaSee;
import xyz.erupt.notice.constant.AnnouncementStatus;
import xyz.erupt.notice.model.NoticeAnnouncement;

import java.util.List;

/**
 * The latest open announcements, for whoever may open the announcement page.
 */
@Component
public class AnnouncementWidget implements EruptWidget<Void> {

    private static final int ROWS = 8;

    private static final String TITLE = LambdaSee.field(NoticeAnnouncement::getTitle), STATUS = LambdaSee.field(NoticeAnnouncement::getStatus),
            TIME = LambdaSee.field(NoticeAnnouncement::getCreateTime);

    @Resource
    private EruptService eruptService;

    @Override
    public String code() {
        return "notice.announcement";
    }

    @Override
    public String name() {
        return "Announcement";
    }

    @Override
    public Kind kind() {
        return Kind.LIST;
    }

    @Override
    public String desc() {
        return "home.widget.desc.announcement";
    }

    @Override
    public String icon() {
        return "fa fa-bullhorn";
    }

    @Override
    public Size size() {
        return new Size(12, 5, 8, 3);
    }

    @Override
    public int sort() {
        return 50;
    }

    @Override
    public String menu() {
        return NoticeAnnouncement.class.getSimpleName();
    }

    // the announcement page searched for the open ones, newest first
    @Override
    public Object data() {
        TableQuery query = new TableQuery();
        query.setPageIndex(1);
        query.setPageSize(ROWS);
        query.setCondition(List.of(new Condition(STATUS, AnnouncementStatus.OPEN.name(), QueryExpression.EQ)));
        return eruptService.getEruptData(EruptCoreService.getErupt(this.menu()), query, null).getList().stream()
                .map(it -> new Row(it.get(TITLE), null, it.get(TIME), "/build/table/" + this.menu())).toList();
    }

}
