package xyz.erupt.core.service;


import xyz.erupt.annotation.config.Comment;
import xyz.erupt.annotation.fun.PowerObject;
import xyz.erupt.core.query.Aggregate;
import xyz.erupt.core.query.Column;
import xyz.erupt.core.query.EruptQuery;
import xyz.erupt.core.view.EruptModel;
import xyz.erupt.core.view.Page;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * @author YuePeng
 * date 10/10/18.
 */
public interface IEruptDataService {

    @Comment("Define data source capabilities")
    default PowerObject power() {
        return new PowerObject();
    }

    @Comment("Retrieve data by primary key id")
    Object findDataById(EruptModel eruptModel, @Comment("Primary key value") Object id);

    @Comment("Retrieve several records by primary key, in the order asked for; a record that does not exist is left out. " +
            "One read per key unless the store overrides it with a single query")
    default List<Object> findDataByIds(EruptModel eruptModel, @Comment("Primary key values") Collection<?> ids) {
        List<Object> list = new ArrayList<>();
        for (Object id : ids) {
            Object data = this.findDataById(eruptModel, id);
            if (null != data) list.add(data);
        }
        return list;
    }

    @Comment("Query paginated data")
    Page queryList(EruptModel eruptModel, @Comment("Pagination object") Page page, @Comment("Conditions") EruptQuery eruptQuery);

    @Comment("Of the rows with the given keys, the keys (as text) of those whose to-many field holds anything; " +
            "null when the source cannot tell")
    default Set<String> filledKeys(EruptModel eruptModel, @Comment("To-many field") String field, @Comment("Primary key values") Collection<?> ids) {
        return null;
    }

    @Comment("Number of rows the conditions match; a source with a cheaper way than a one-row page overrides this")
    default long count(EruptModel eruptModel, @Comment("Conditions") EruptQuery eruptQuery) {
        return this.queryList(eruptModel, new Page(1, 1), eruptQuery).getTotal();
    }

    @Comment("Column totals over every row the conditions match, keyed by column; null when the source cannot aggregate")
    default Map<String, Object> aggregate(EruptModel eruptModel, @Comment("Conditions") EruptQuery eruptQuery, @Comment("Columns and their statistic") List<Aggregate> aggregates) {
        return null;
    }

    @Comment("Query data by columns")
    Collection<Map<String, Object>> queryColumn(EruptModel eruptModel, @Comment("Column information") List<Column> columns, @Comment("Conditions") EruptQuery eruptQuery);

    @Comment("Add data")
    void addData(EruptModel eruptModel, @Comment("Data object") Object object);

    @Comment("Edit data")
    void editData(EruptModel eruptModel, @Comment("Data object") Object object);

    @Comment("Run one edit: the submitted values are written onto the loaded row, beforeUpdate runs, then editData. " +
            "A store whose session flushes before a query holds that back here, so a query in a DataProxy " +
            "neither writes the half-applied row nor trips over the submitted copies it now holds")
    default void editScope(EruptModel eruptModel, @Comment("The edit") Runnable edit) {
        edit.run();
    }

    @Comment("Values of the fields added to the model at runtime (erupt-designer extend mode) for one record, " +
            "keyed by field name; the store keeps them in extension columns of the model's table")
    default Map<String, Object> readExtend(EruptModel eruptModel, @Comment("Primary key value") Object id) {
        return Map.of();
    }

    @Comment("Write values of the fields added to the model at runtime to one record that already exists")
    default void writeExtend(EruptModel eruptModel, @Comment("Primary key value") Object id, @Comment("Values by field name") Map<String, Object> values) {
        if (!values.isEmpty()) throw new UnsupportedOperationException("This store cannot hold added fields");
    }

    @Comment("Delete data")
    void deleteData(EruptModel eruptModel, @Comment("Data object") Object object);

    @Comment("Batch insert")
    default void batchAddData(EruptModel eruptModel, @Comment("Data objects") List<?> objects) {
        for (Object o : objects) this.addData(eruptModel, o);
    }

    @Comment("Batch delete")
    default void batchDelete(EruptModel eruptModel, @Comment("Data objects") List<?> objects) {
        for (Object o : objects) this.deleteData(eruptModel, o);
    }

}
