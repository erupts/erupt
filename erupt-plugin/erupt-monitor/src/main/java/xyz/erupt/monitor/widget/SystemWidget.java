package xyz.erupt.monitor.widget;

import org.springframework.stereotype.Component;
import xyz.erupt.core.i18n.I18nTranslate;
import xyz.erupt.core.util.EruptInformation;
import xyz.erupt.core.widget.EruptWidget;
import xyz.erupt.monitor.constant.MonitorConstant;
import xyz.erupt.monitor.vo.Server;

import java.util.List;

/**
 * What the server runs on and since when, for whoever may open the server monitor.
 */
@Component
public class SystemWidget implements EruptWidget<Void> {

    @Override
    public String code() {
        return "monitor.system";
    }

    @Override
    public String name() {
        return "System Info";
    }

    @Override
    public Kind kind() {
        return Kind.LIST;
    }

    @Override
    public String desc() {
        return "home.widget.desc.system";
    }

    @Override
    public String icon() {
        return "fa fa-info-circle";
    }

    @Override
    public Size size() {
        return new Size(8, 5, 6, 3);
    }

    @Override
    public int sort() {
        return 61;
    }

    @Override
    public String menu() {
        return MonitorConstant.MENU_SERVER;
    }

    // what the server monitor reads, a line each
    @Override
    public Object data() {
        Server server = new Server();
        return List.of(row("Operating System", server.getSys().getName() + " " + server.getSys().getArch()), row("Hostname", server.getSys().getHostName()),
                row("Java", server.getJvm().getVersion()), row("Erupt", EruptInformation.getEruptVersion()),
                new Row(I18nTranslate.$translate("Started"), null, server.getStartupDate(), this.menu()));
    }

    private Row row(String label, Object value) {
        return new Row(I18nTranslate.$translate(label), value, null, this.menu());
    }

}
