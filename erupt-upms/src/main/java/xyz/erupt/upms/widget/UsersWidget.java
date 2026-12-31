package xyz.erupt.upms.widget;

import jakarta.annotation.Resource;
import org.springframework.stereotype.Component;
import xyz.erupt.core.service.EruptCoreService;
import xyz.erupt.core.service.EruptService;
import xyz.erupt.core.view.TableQuery;
import xyz.erupt.core.widget.EruptWidget;
import xyz.erupt.upms.model.EruptUser;

import java.util.List;

/**
 * How many users there are, for whoever may open user management.
 */
@Component
public class UsersWidget implements EruptWidget<Void> {

    @Resource
    private EruptService eruptService;

    @Override
    public String code() {
        return "upms.users";
    }

    @Override
    public String name() {
        return "Users";
    }

    @Override
    public String desc() {
        return "home.widget.desc.users";
    }

    @Override
    public String icon() {
        return "fa fa-user";
    }

    @Override
    public Kind kind() {
        return Kind.STAT;
    }

    @Override
    public int sort() {
        return 40;
    }

    @Override
    public String menu() {
        return EruptUser.class.getSimpleName();
    }

    // the total of the user page: the users this one may see there, not the table's
    @Override
    public Object data() {
        TableQuery query = new TableQuery();
        query.setPageIndex(1);
        query.setPageSize(1);
        return List.of(new Stat(null, eruptService.getEruptData(EruptCoreService.getErupt(this.menu()), query, null).getTotal()));
    }

}
