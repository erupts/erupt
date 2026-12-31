package xyz.erupt.upms.widget;

import lombok.Getter;
import lombok.Setter;
import xyz.erupt.annotation.config.QueryExpression;

import java.util.List;

/**
 * What a business data tile shows ({@link DataWidget}).
 *
 * @author YuePeng
 * date 2026/12/31
 */
@Getter
@Setter
public class DataConfig {

    // the table, by the name of its erupt
    private String erupt;

    private Show show = Show.NUMBER;

    // the column whose total is shown (the key it has in a row), null for how many records there are
    private String total;

    private List<Filter> filters = List.of();

    // the columns of a list by the keys they have in a row, null for the first of the table's own page
    private List<String> columns;

    private Integer rows = 5;

    public enum Show {NUMBER, LIST}

    /**
     * One condition of the table's search bar.
     */
    @Getter
    @Setter
    public static class Filter {

        private String key;

        private QueryExpression expression;

        private Object value;

        // of a date in place of the value: this many days up to today, whenever it is asked
        private Integer days;

        // the search bar's own note of it, to fill the bar with again
        private Object state;

        // set on the way out for a user whose role hides the field: which one it is, and nothing of what it asks
        private boolean denied;

    }

}
