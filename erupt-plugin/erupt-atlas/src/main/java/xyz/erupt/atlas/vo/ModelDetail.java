package xyz.erupt.atlas.vo;

import java.util.List;

/**
 * Everything the registry knows about one model, fetched on demand: the graph payload carries
 * counts only, and field lists for 70 models would dwarf the graph itself.
 * <p>
 * route opens the model's own page through a menu the caller may open, null when there is none.
 * access lists every menu that opens the model with the enabled roles holding it: who can see it.
 *
 * @author YuePeng
 */
public record ModelDetail(String name, String label, String desc, String source, String table,
                          String kind, boolean runtime, String primaryKey, List<String> power,
                          List<String> dataProxy, List<Field> fields, List<CubeItem> cubeItems,
                          String route, List<Access> access) {

    /** reference is the erupt this field points at, null for a plain value field */
    public record Field(String name, String title, String type, boolean required, boolean searchable,
                        String reference) {
    }

    /** menu is the menu's display name; roles are the names of the enabled roles granted it */
    public record Access(String menu, String type, List<String> roles) {
    }

    /** role: dimension | measure */
    public record CubeItem(String name, String title, String role, String type, String sql) {
    }

}
