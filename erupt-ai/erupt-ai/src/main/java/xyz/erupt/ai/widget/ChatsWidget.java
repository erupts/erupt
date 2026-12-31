package xyz.erupt.ai.widget;

import jakarta.annotation.Resource;
import org.springframework.stereotype.Component;
import xyz.erupt.ai.constants.AiConst;
import xyz.erupt.ai.controller.ChatController;
import xyz.erupt.core.widget.EruptWidget;

/**
 * The signed-in user's latest AI chats, for whoever may open the chat page.
 */
@Component
public class ChatsWidget implements EruptWidget<Void> {

    private static final int ROWS = 8;

    @Resource
    private ChatController chatController;

    @Override
    public String code() {
        return "ai.chats";
    }

    @Override
    public String name() {
        return "AI Chat";
    }

    @Override
    public Kind kind() {
        return Kind.LIST;
    }

    @Override
    public String desc() {
        return "home.widget.desc.chats";
    }

    @Override
    public String icon() {
        return "fa fa-comments-o";
    }

    @Override
    public Size size() {
        return new Size(8, 5, 6, 3);
    }

    @Override
    public int sort() {
        return 80;
    }

    @Override
    public String menu() {
        return AiConst.AI_CHAT;
    }

    // the first page of the chat page's own list: the controller asks for the user's chats, no one else's come back
    @Override
    public Object data() {
        return chatController.chats(ROWS, 1).getData().getList().stream()
                .map(it -> new Row(it.getTitle(), null, it.getCreatedTime(), this.menu())).toList();
    }

}
