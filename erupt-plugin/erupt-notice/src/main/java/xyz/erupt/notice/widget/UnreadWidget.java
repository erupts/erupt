package xyz.erupt.notice.widget;

import jakarta.annotation.Resource;
import org.springframework.stereotype.Component;
import xyz.erupt.core.widget.EruptWidget;
import xyz.erupt.notice.controller.EruptNoticeController;

import java.util.List;

/**
 * The notices the signed-in user has not read yet.
 */
@Component
public class UnreadWidget implements EruptWidget<Void> {

    @Resource
    private EruptNoticeController eruptNoticeController;

    @Override
    public String code() {
        return "notice.unread";
    }

    // a key of erupt-web, where the welcome page already names this number
    @Override
    public String name() {
        return "home.unread";
    }

    @Override
    public String desc() {
        return "home.widget.desc.unread";
    }

    @Override
    public String icon() {
        return "fa fa-bell";
    }

    @Override
    public Kind kind() {
        return Kind.STAT;
    }

    @Override
    public int sort() {
        return 10;
    }

    @Override
    public boolean preset() {
        return true;
    }

    @Override
    public int refresh() {
        return 60;
    }

    @Override
    public Object data() {
        return List.of(new Stat(null, eruptNoticeController.unreadCount().getData()));
    }

}
