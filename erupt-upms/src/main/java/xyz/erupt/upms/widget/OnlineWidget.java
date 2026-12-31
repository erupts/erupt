package xyz.erupt.upms.widget;

import jakarta.annotation.Resource;
import org.springframework.stereotype.Component;
import xyz.erupt.core.service.EruptCoreService;
import xyz.erupt.core.service.EruptService;
import xyz.erupt.core.view.TableQuery;
import xyz.erupt.core.widget.EruptWidget;
import xyz.erupt.upms.model.online.EruptOnline;

import java.util.List;

/**
 * How many users are signed in now, for whoever may open the online users page.
 */
@Component
public class OnlineWidget implements EruptWidget<Void> {

    @Resource
    private EruptService eruptService;

    @Override
    public String code() {
        return "upms.online";
    }

    @Override
    public String name() {
        return "Online Users";
    }

    @Override
    public String desc() {
        return "home.widget.desc.online";
    }

    @Override
    public String icon() {
        return "fa fa-users";
    }

    @Override
    public Kind kind() {
        return Kind.STAT;
    }

    @Override
    public int sort() {
        return 12;
    }

    @Override
    public boolean preset() {
        return true;
    }

    @Override
    public String menu() {
        return EruptOnline.class.getSimpleName();
    }

    @Override
    public int refresh() {
        return 60;
    }

    // the total of the online users page: one number under the tile's own title needs no label
    @Override
    public Object data() {
        TableQuery query = new TableQuery();
        query.setPageIndex(1);
        query.setPageSize(1);
        return List.of(new Stat(null, eruptService.getEruptData(EruptCoreService.getErupt(this.menu()), query, null).getTotal()));
    }

}
