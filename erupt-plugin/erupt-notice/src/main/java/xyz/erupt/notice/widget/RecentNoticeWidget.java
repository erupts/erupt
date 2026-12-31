package xyz.erupt.notice.widget;

import jakarta.annotation.Resource;
import org.springframework.stereotype.Component;
import xyz.erupt.core.i18n.I18nTranslate;
import xyz.erupt.core.widget.EruptWidget;
import xyz.erupt.notice.controller.EruptNoticeController;

/**
 * The latest notices sent to the signed-in user, read or not.
 */
@Component
public class RecentNoticeWidget implements EruptWidget<Void> {

    private static final int ROWS = 8;

    @Resource
    private EruptNoticeController eruptNoticeController;

    @Override
    public String code() {
        return "notice.recent";
    }

    @Override
    public String name() {
        return "Recent Notices";
    }

    @Override
    public Kind kind() {
        return Kind.LIST;
    }

    @Override
    public String desc() {
        return "home.widget.desc.notice-recent";
    }

    @Override
    public String icon() {
        return "fa fa-envelope-o";
    }

    @Override
    public Size size() {
        return new Size(12, 5, 8, 3);
    }

    @Override
    public int sort() {
        return 51;
    }

    @Override
    public int refresh() {
        return 60;
    }

    // the first page of the user's own message box: the controller asks for the receiver, no one else's come back
    @Override
    public Object data() {
        return eruptNoticeController.messages(1, ROWS, null, null, null).getData().getList().stream()
                .map(it -> new Row(it.getNoticeLog().getTitle(), I18nTranslate.$translate(it.getStatus().name()), it.getCreateTime(), null)).toList();
    }

}
