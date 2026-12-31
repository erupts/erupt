package xyz.erupt.monitor.widget;

import jakarta.annotation.Resource;
import org.springframework.stereotype.Component;
import oshi.SystemInfo;
import xyz.erupt.core.i18n.I18nTranslate;
import xyz.erupt.core.widget.EruptWidget;
import xyz.erupt.monitor.constant.MonitorConstant;
import xyz.erupt.monitor.service.CpuSampleService;
import xyz.erupt.monitor.vo.Jvm;
import xyz.erupt.monitor.vo.Mem;

/**
 * CPU, memory and JVM heap in use, for whoever may open the server monitor.
 */
@Component
public class ServerWidget implements EruptWidget<ServerConfig> {

    @Resource
    private CpuSampleService cpuSampleService;

    @Override
    public String code() {
        return "monitor.server";
    }

    @Override
    public String name() {
        return "Service Monitoring";
    }

    @Override
    public Kind kind() {
        return Kind.STAT;
    }

    @Override
    public String desc() {
        return "home.widget.desc.server";
    }

    @Override
    public String icon() {
        return "fa fa-server";
    }

    @Override
    public Size size() {
        return new Size(8, 5, 6, 2);
    }

    @Override
    public int sort() {
        return 22;
    }

    @Override
    public boolean preset() {
        return true;
    }

    @Override
    public String menu() {
        return MonitorConstant.MENU_SERVER;
    }

    @Override
    public int refresh() {
        return 30;
    }

    @Override
    public Class<ServerConfig> config() {
        return ServerConfig.class;
    }

    @Override
    public Object data(ServerConfig config) {
        return config.getShown().stream().sorted().map(it -> stat(I18nTranslate.$translate(it.name()), switch (it) {
            case CPU -> cpuSampleService.sample().getUsage();
            case MEMORY -> new Mem(new SystemInfo()).getUsage();
            case JVM -> new Jvm().getUsage();
        })).toList();
    }

    // the monitor formats a usage as "12.34%", with a comma in some locales; a tile has room for whole percents
    private static Stat stat(String label, String usage) {
        double percent = Double.parseDouble(usage.replaceAll("[^\\d,.]", "").replace(',', '.'));
        return new Stat(label, Math.round(percent) + "%", percent);
    }

}
