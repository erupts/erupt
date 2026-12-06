package xyz.erupt.annotation.vis;

import org.intellij.lang.annotations.Language;
import xyz.erupt.annotation.config.Comment;

/**
 * Options of a {@code Vis.Type.MATRIX} view: the records pivoted into a grid, one row per value
 * of {@link #rowField()}, one column per value of {@link #columnField()}, a cell holding the
 * {@link #valueField()} of the record at their crossing. Filling an empty cell adds that record,
 * changing it saves the one field, clearing it deletes the record.
 * <p>
 * Both axes list every option of their field (a CHOICE's items or what its fetchHandler returns),
 * not only the values stored, so what is not set shows as an empty cell. A cell is one record
 * only while every other required field is pinned by the search or the link tree; until then the
 * view asks for them.
 *
 * @author YuePeng
 * date 2026-12-06
 */
public @interface MatrixView {

    @Language(value = "hql", prefix = "select ", suffix = " from")
    String rowField();

    @Language(value = "hql", prefix = "select ", suffix = " from")
    String columnField();

    @Comment("Field shown and edited in the cells; empty: a cell is a checkbox, ticked while its record exists")
    @Language(value = "hql", prefix = "select ", suffix = " from")
    String valueField() default "";

}
