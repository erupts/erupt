package xyz.erupt.upms.widget;

import jakarta.annotation.Resource;
import org.springframework.stereotype.Component;
import xyz.erupt.core.i18n.I18nTranslate;
import xyz.erupt.core.service.EruptCoreService;
import xyz.erupt.core.service.EruptService;
import xyz.erupt.core.view.TableQuery;
import xyz.erupt.core.widget.EruptWidget;
import xyz.erupt.linq.lambda.LambdaSee;
import xyz.erupt.upms.model.log.EruptLoginLog;

import java.util.Set;

/**
 * The latest logins, for whoever may open the login log.
 */
@Component
public class LoginLogWidget implements EruptWidget<Void> {

    private static final int ROWS = 8;

    // what a login from the server itself is logged as; a role may hide the column, the value is null then
    private static final Set<String> LOOPBACK = Set.of("0:0:0:0:0:0:0:1", "::1", "127.0.0.1");

    private static final String USER = LambdaSee.field(EruptLoginLog::getUserName), IP = LambdaSee.field(EruptLoginLog::getIp),
            TIME = LambdaSee.field(EruptLoginLog::getLoginTime);

    @Resource
    private EruptService eruptService;

    @Override
    public String code() {
        return "upms.login-log";
    }

    @Override
    public String name() {
        return "Login Log";
    }

    @Override
    public Kind kind() {
        return Kind.LIST;
    }

    @Override
    public String desc() {
        return "home.widget.desc.login-log";
    }

    @Override
    public String icon() {
        return "fa fa-sign-in";
    }

    @Override
    public Size size() {
        return new Size(24, 5, 8, 3);
    }

    @Override
    public int sort() {
        return 30;
    }

    @Override
    public boolean preset() {
        return true;
    }

    @Override
    public String menu() {
        return EruptLoginLog.class.getSimpleName();
    }

    // the first page of the login log, newest first, as its own page lists it
    @Override
    public Object data() {
        TableQuery query = new TableQuery();
        query.setPageIndex(1);
        query.setPageSize(ROWS);
        return eruptService.getEruptData(EruptCoreService.getErupt(this.menu()), query, null).getList().stream()
                .map(it -> new Row(it.get(USER), LOOPBACK.contains(String.valueOf(it.get(IP))) ? I18nTranslate.$translate("Local") : it.get(IP), it.get(TIME),
                        "/build/table/" + this.menu())).toList();
    }

}
