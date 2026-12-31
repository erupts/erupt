package xyz.erupt.monitor.widget;

import org.springframework.stereotype.Component;

import java.util.HashSet;
import java.util.Set;
import oshi.SystemInfo;
import xyz.erupt.core.widget.EruptWidget;
import xyz.erupt.monitor.constant.MonitorConstant;
import xyz.erupt.monitor.util.SystemUtil;

/**
 * How full each disk is, for whoever may open the server monitor.
 */
@Component
public class DiskWidget implements EruptWidget<Void> {

    @Override
    public String code() {
        return "monitor.disk";
    }

    @Override
    public String name() {
        return "Disk";
    }

    @Override
    public Kind kind() {
        return Kind.STAT;
    }

    @Override
    public String desc() {
        return "home.widget.desc.disk";
    }

    @Override
    public String icon() {
        return "fa fa-hdd-o";
    }

    @Override
    public Size size() {
        return new Size(8, 3, 6, 3);
    }

    @Override
    public int sort() {
        return 60;
    }

    @Override
    public String menu() {
        return MonitorConstant.MENU_SERVER;
    }

    @Override
    public int refresh() {
        return 60;
    }

    // a mount per bar, counted as the monitor counts them. Left out: a pseudo file system, which holds nothing to
    // divide by, and what would repeat a bar already drawn (macOS mounts several volumes of one disk)
    @Override
    public Object data() {
        Set<String> seen = new HashSet<>();
        return new SystemInfo().getOperatingSystem().getFileSystem().getFileStores().stream()
                // macOS keeps its own volumes there, none of them the user's to fill
                .filter(it -> it.getTotalSpace() > 0 && !it.getMount().startsWith("/System/Volumes/")).map(it -> {
            long used = it.getTotalSpace() - it.getUsableSpace();
            return new Stat(it.getMount(), SystemUtil.formatByte(used) + " / " + SystemUtil.formatByte(it.getTotalSpace()), used * 100.0 / it.getTotalSpace());
        }).filter(it -> seen.add(String.valueOf(it.value()))).toList();
    }

}
