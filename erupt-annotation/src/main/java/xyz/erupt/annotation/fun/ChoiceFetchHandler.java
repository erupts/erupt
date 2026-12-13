package xyz.erupt.annotation.fun;

import xyz.erupt.annotation.config.Comment;

import java.util.List;

/**
 * @author YuePeng
 * date 2019-07-25.
 */
public interface ChoiceFetchHandler<MODEL> {

    @Comment("Fetch dropdown list")
    List<VLModel> fetch(String[] params);

    @Comment("Linked filtering for dropdown list; result must include all options from fetch()")
    default List<VLModel> fetchFilter(MODEL model, String[] params) {
        return this.fetch(params);
    }

    /**
     * @param parent the form a sub-table's row sits in, for a field whose options follow it
     *               ({@code dependField = ChoiceType.PARENT + field}); null for a field of the form itself
     */
    @Comment("Linked filtering for a row of a sub-table, by the form the row sits in")
    default List<VLModel> fetchFilter(MODEL model, Object parent, String[] params) {
        return this.fetchFilter(model, params);
    }

}
