package xyz.erupt.upms.widget;

import xyz.erupt.core.widget.EruptWidget;

/**
 * A tile the home page draws from what it holds itself: the signed-in user, their menus, what the
 * browser remembers of them. Here it is only offered, so it takes a place in a layout like any other.
 *
 * @param name an i18n key of erupt-web, which is where its texts live; so is desc
 */
public record ShellWidget(String code, String name, String desc, String icon, Size size, int sort) implements EruptWidget<Void> {

    @Override
    public Kind kind() {
        return Kind.SHELL;
    }

    @Override
    public boolean preset() {
        return true;
    }

}
