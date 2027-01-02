package xyz.erupt.core.widget;

import java.util.List;

/**
 * A tile a module offers for the home page, the way an app offers widgets to a desktop.
 * <p>
 * Register by declaring the implementation a Spring bean. The home page lists the widgets the
 * signed-in user may see, lets them place the ones they want, and asks each placed widget for
 * its data. What a widget shows is one of a few shapes ({@link Kind}) the page already knows how
 * to draw, so a module adds a widget without touching the frontend.
 * <p>
 * A widget with settings names their class in {@link #config()} and may be placed any number of times,
 * each tile with settings of its own; one without is placed once.
 *
 * @param <C> the settings of a tile, Void for none
 * @author YuePeng
 */
public interface EruptWidget<C> {

    // kept in every saved layout: unique across modules, never renamed
    String code();

    // an i18n key of the module, or plain text
    String name();

    // one line telling what it shows, an i18n key or plain text
    default String desc() {
        return "";
    }

    // as a menu names its icon: fa fa-users
    default String icon() {
        return "";
    }

    Kind kind();

    // how large it starts on the page, how small it can be dragged and along which sides; left unsaid, a number card of one size
    default Size size() {
        return Size.fixed(6, 2);
    }

    // its place in the list and in the layout a user starts from, smaller first
    default int sort() {
        return 100;
    }

    // on a home page nobody has arranged yet; the rest wait in the list to be picked
    default boolean preset() {
        return false;
    }

    // the menu value a user must hold to see it; empty for everyone signed in
    default String menu() {
        return "";
    }

    // Whether the current user is one it is for, where holding the menu does not say: which side of a tenant they are on
    default boolean offered() {
        return true;
    }

    // Beside which others of its module it is listed, where one module offers many: what they are of, as plain text
    default String group() {
        return "";
    }

    // An @Erupt form as a row operation takes one: the page draws it beside the tile, and what comes back has met the
    // rules of its fields. A new tile has the values its fields start with
    default Class<C> config() {
        return null;
    }

    // What of a tile's settings the current user may be sent, null when the tile is not theirs to see. A layout is
    // read by all its users: where settings name what a role hides, this keeps it back
    default C allowed(C config) {
        return config;
    }

    // What of a tile's settings is sent to a user who may not see it, where it stands on the home page: what the page
    // needs to draw it, and nothing of what it asks
    default C outline(C config) {
        return config;
    }

    /**
     * Data of a tile on the home page, for a user who may not see the widget: whoever put it there
     * meant it for all. The menu is not asked for; what a role hides of rows and fields stays hidden.
     *
     * @param config the tile's settings as they were saved
     * @param asked  what the browser sent, anything at all: null, or what a widget that is asked with more than its settings is to check
     */
    default Object given(C config, C asked) {
        return this.data(config);
    }

    /**
     * STAT: {@code List<Stat>}, LIST and LINKS: {@code List<Row>}, a LIST also {@link Listing}, FRAME: the url of the page to embed, SHELL: nothing,
     * MODULE: whatever the module's own tile in the frontend draws. Settings come from the browser, saved or not:
     * what they name is to be checked against the current user here.
     * <p>
     * {@link #menu()} only decides who sees the tile. Rows of an erupt model are to be read through
     * {@code EruptService.getEruptData}, the road its own page takes: a query of one's own shows the
     * rows and fields the user's roles hide from them there.
     */
    default Object data(C config) {
        return this.data();
    }

    // of a widget without settings
    default Object data() {
        return null;
    }

    // the module offering it, read off the package: xyz.erupt.monitor.widget.X → monitor
    default String module() {
        String[] parts = this.getClass().getPackageName().split("\\.");
        return parts[Math.min(2, parts.length - 1)];
    }

    // SHELL: drawn by the page from what it holds itself (the menus, the user, what the browser remembers), by its code
    // MODULE: drawn, its head included, by the tile the frontend has for the module offering it
    // DATA: the records of a business table, set up with the table's own search bar (DataWidget in erupt-upms)
    // LINKS: rows as a grid of icons, each a way somewhere
    enum Kind {STAT, LIST, LINKS, FRAME, SHELL, MODULE, DATA}

    // the sides of a tile its user may drag to another size
    enum Resize {BOTH, WIDTH, HEIGHT, NONE}

    // columns and rows on the page's grid of 24 columns
    record Size(int cols, int rows, int minCols, int minRows, Resize resize) {

        public Size(int cols, int rows, int minCols, int minRows) {
            this(cols, rows, minCols, minRows, Resize.BOTH);
        }

        public Size(int cols, int rows) {
            this(cols, rows, Math.min(cols, 4), Math.min(rows, 2));
        }

        // Of one size, for a tile that says all it has to in the size it comes in. A layout may still give it
        // another width: a row of the layout a user starts from is filled by widening its tiles
        public static Size fixed(int cols, int rows) {
            return new Size(cols, rows, Math.min(cols, 4), rows, Resize.NONE);
        }

    }

    // a percent (0-100) draws a bar under the value
    record Stat(String label, Object value, Number percent) {
        public Stat(String label, Object value) {
            this(label, value, null);
        }
    }

    /**
     * @param path    the route the page opens when the row is clicked, null for none
     * @param content what the row is about, shown where the tile is wide
     * @param icon    as a menu names its icon, in the color given
     */
    record Row(Object title, Object desc, Object time, String path, Clock clock, String content, String icon, String color) {
        public Row(Object title, Object desc, Object time, String path) {
            this(title, desc, time, path, Clock.AT, null, null, null);
        }
    }

    // how the time of a row is told: when it was, how long since, how long until
    enum Clock {AT, SINCE, UNTIL}

    /**
     * Rows out of more. A tile too small for them shows how many there are.
     *
     * @param name  what the tile calls itself, null for the name of the widget
     * @param since when the longest waiting of them came, said beside the number unless a note is
     * @param note  said beside the number
     * @param none  said when there are no rows
     */
    record Listing(String name, Number total, Object since, String note, String none, List<Row> rows) {
    }

}
