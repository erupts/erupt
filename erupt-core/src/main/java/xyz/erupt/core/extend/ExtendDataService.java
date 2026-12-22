package xyz.erupt.core.extend;

import xyz.erupt.annotation.config.Comment;
import xyz.erupt.core.invoke.DataProcessorManager;
import xyz.erupt.core.service.IEruptDataService;
import xyz.erupt.core.view.EruptModel;

import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * What a data service implements beside {@link IEruptDataService} to hold the fields added to a model
 * at runtime (erupt-designer extend mode). A store that cannot hold them does not implement it, so
 * whether a model can be extended is asked of the type: {@link #of(EruptModel)}.
 *
 * @author YuePeng
 * date 2026-12-23
 */
public interface ExtendDataService {

    @Comment("The model's store, when it can hold added fields")
    static Optional<ExtendDataService> of(EruptModel eruptModel) {
        return DataProcessorManager.getEruptDataProcessor(eruptModel.getClazz()) instanceof ExtendDataService store
                ? Optional.of(store) : Optional.empty();
    }

    @Comment("Values of the fields added to the model at runtime for one record, keyed by field name; " +
            "the store keeps them in extension columns of the model's table")
    Map<String, Object> readExtend(EruptModel eruptModel, @Comment("Primary key value") Object id);

    @Comment("Write values of the fields added to the model at runtime to one record that already exists")
    void writeExtend(EruptModel eruptModel, @Comment("Primary key value") Object id, @Comment("Values by field name") Map<String, Object> values);

    @Comment("Where the model's added fields are kept and what adding a column there costs")
    ExtendStore extendStore(EruptModel eruptModel);

    @Comment("How many records the model's table holds, all of them whatever the model filters: what a table rewrite has to move")
    long extendRows(EruptModel eruptModel);

    @Comment("The columns (or document keys) the model's table already holds")
    List<ExtendColumn> extendColumns(EruptModel eruptModel);

    @Comment("Add the columns the table does not have yet; one that exists is left as it is, so adding is safe to repeat")
    void addExtendColumns(EruptModel eruptModel, @Comment("Kind by column name") Map<String, ExtendColumnType> columns);

}
