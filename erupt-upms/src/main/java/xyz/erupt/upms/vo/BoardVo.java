package xyz.erupt.upms.vo;

import java.util.List;

/**
 * A board of widgets as its page opens it.
 *
 * @param code    "home", or the code of the workbench
 * @param name    the workbench's name, null for the home page
 * @param shared  the layout everyone is given, null while nobody set one
 * @param keeper  the user may set that layout
 * @param kept    the shared layout was saved here: without it there is none, or the one the module brings
 * @param brought a module lays this workbench out
 * @param blocked the layout holds tiles, and none the user may see
 */
public record BoardVo(String code, String name, Layout shared, boolean keeper, boolean kept, boolean brought, boolean blocked) {

    /**
     * @param refresh seconds between reloads of the whole page, 0 for none
     */
    public record Layout(List<WidgetTile> tiles, int refresh) {
    }

}
