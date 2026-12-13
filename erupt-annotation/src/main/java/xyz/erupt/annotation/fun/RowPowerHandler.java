package xyz.erupt.annotation.fun;

/**
 * Row-level permissions: which rows of a model the current user may reach. The condition joins
 * every query that lists the model's rows and the check an id passes before its record is opened,
 * changed or deleted, so a row left out is missing to the user on every path.
 *
 * @author YuePeng
 * date 2026-12-06
 */
public interface RowPowerHandler {

    /**
     * @param erupt erupt name
     * @return a condition in the data source's own syntax (HQL for JPA) that only the rows the
     * current user may reach meet; null: every row
     */
    String condition(String erupt);

}
