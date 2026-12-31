package xyz.erupt.upms.vo;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import lombok.Getter;
import lombok.Setter;

/**
 * One tile of a layout: which widget, where, how large, and set up how. The same widget may stand in a layout
 * several times, so a tile is known by an id of its own, made up by the page.
 *
 * @author YuePeng
 * date 2026/12/31
 */
@Getter
@Setter
public class WidgetTile {

    private String id;

    // EruptWidget.code
    private String code;

    // on the grid of 24 columns; without a place the page finds it one
    private Integer x, y, cols, rows;

    // null for the one the widget gives itself
    private String title;

    // seconds between reloads, 0 for none, null for what the widget starts with
    private Integer refresh;

    // of a number made of a table or a chart: as a menu names its icon, null for the widget's own
    private String icon;

    private Hue hue;

    // EruptWidget.config as its form left it, null while nobody set it up.
    // Held as an element: gson reads a written null into no JsonObject
    private JsonElement config;

    public JsonObject getConfig() {
        return config instanceof JsonObject set ? set : null;
    }

    public WidgetTile with(JsonObject config) {
        WidgetTile tile = new WidgetTile();
        tile.id = id;
        tile.code = code;
        tile.x = x;
        tile.y = y;
        tile.cols = cols;
        tile.rows = rows;
        tile.title = title;
        tile.refresh = refresh;
        tile.icon = icon;
        tile.hue = hue;
        tile.config = config;
        return tile;
    }

    // what the number cards beside each other are told apart by; the page has the colors
    public enum Hue {INDIGO, TEAL, AMBER, PINK, VIOLET, SKY}

}
