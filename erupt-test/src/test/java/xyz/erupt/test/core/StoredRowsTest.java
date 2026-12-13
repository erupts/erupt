package xyz.erupt.test.core;

import jakarta.annotation.Resource;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.support.TransactionTemplate;
import xyz.erupt.annotation.constant.SceneEnum;
import xyz.erupt.core.service.EruptCoreService;
import xyz.erupt.core.util.EruptUtil;
import xyz.erupt.core.view.EruptModel;
import xyz.erupt.linq.lambda.LambdaSee;
import xyz.erupt.test.EruptApplicationTests;
import xyz.erupt.test.core.model.StoredRowsItem;
import xyz.erupt.test.core.model.StoredRowsModel;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A sub-table that owns its rows (orphanRemoval): the form's rows are written onto the stored
 * ones, so the collection Hibernate tracks is never swapped for another.
 */
class StoredRowsTest extends EruptApplicationTests {

    @Resource
    private TransactionTemplate transactionTemplate;

    @Test
    void aRecordWithStoredRowsIsSavedAgainThoughAQueryRunsBeforeTheSave() {
        EruptModel model = EruptCoreService.getErupt(StoredRowsModel.class.getSimpleName());
        Long id = transactionTemplate.execute(tx -> {
            StoredRowsModel record = new StoredRowsModel();
            record.setName("stored rows");
            record.setItems(new HashSet<>(List.of(item("kept", 1), item("dropped", 2))));
            eruptDao.persist(record);
            return record.getId();
        });
        try {
            transactionTemplate.executeWithoutResult(tx -> {
                StoredRowsModel stored = eruptDao.find(StoredRowsModel.class, id);
                StoredRowsItem kept = stored.getItems().stream().filter(it -> "kept".equals(it.getName())).findFirst().orElseThrow();
                // the form sends one row back with its id and a new amount, drops the other, adds a third
                StoredRowsItem sent = item("kept", 5);
                sent.setId(kept.getId());
                StoredRowsModel form = new StoredRowsModel();
                form.setItems(new HashSet<>(List.of(sent, item("added", 3))));
                EruptUtil.dataTargetField(model.getEruptFieldMap().get(LambdaSee.field(StoredRowsModel::getItems)), form, stored, SceneEnum.EDIT);
                assertTrue(stored.getItems().contains(kept), "the stored row stays, written onto");
                // what a DataProxy's query before the save sets off
                eruptDao.lambdaQuery(StoredRowsModel.class).eq(StoredRowsModel::getId, id).list();
            });
            Map<String, Integer> saved = new HashMap<>();
            transactionTemplate.executeWithoutResult(tx -> eruptDao.find(StoredRowsModel.class, id).getItems().forEach(it -> saved.put(it.getName(), it.getAmount())));
            assertEquals(Map.of("kept", 5, "added", 3), saved);
        } finally {
            transactionTemplate.executeWithoutResult(tx -> eruptDao.delete(eruptDao.find(StoredRowsModel.class, id)));
        }
    }

    private static StoredRowsItem item(String name, int amount) {
        StoredRowsItem item = new StoredRowsItem();
        item.setName(name);
        item.setAmount(amount);
        return item;
    }

}
