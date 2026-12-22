package xyz.erupt.core.extend;

/**
 * Where a model's added fields are kept, and what adding a column there costs.
 *
 * @param table   the table or collection
 * @param product the store and its version, as it names itself
 * @author YuePeng
 * date 2026-12-20
 */
public record ExtendStore(String table, String product, Cost addCost) {

    public enum Cost {
        // nothing is declared: a document simply carries the new key
        NONE,
        // a change of the table's definition only: quick whatever the size, behind a short exclusive lock
        METADATA,
        // the table is rewritten: time and locking grow with its rows
        REWRITE,
        // not known for this store: to be taken for a rewrite
        UNKNOWN
    }

}
