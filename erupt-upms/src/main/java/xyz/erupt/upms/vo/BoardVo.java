package xyz.erupt.upms.vo;

import java.util.List;

/**
 * A board of widgets as its page opens it.
 *
 * @param code    "home", or the code of the workbench
 * @param name    the workbench's name, null for the home page
 * @param mine    the layout the user made of it, null while they made none
 * @param shared  the layout its users start from, null while nobody set one
 * @param keeper  the user may set the layout everyone starts from
 * @param blocked the layout the page opens on holds tiles, and none the user may see
 */
public record BoardVo(String code, String name, List<WidgetTile> mine, List<WidgetTile> shared, boolean keeper, boolean blocked) {
}
