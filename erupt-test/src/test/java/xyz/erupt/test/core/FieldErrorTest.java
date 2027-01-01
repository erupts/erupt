package xyz.erupt.test.core;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import jakarta.annotation.Resource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.annotation.Transactional;
import xyz.erupt.core.context.MetaContext;
import xyz.erupt.core.context.MetaUser;
import xyz.erupt.core.exception.EruptApiErrorTip;
import xyz.erupt.core.i18n.I18nTranslate;
import xyz.erupt.core.service.EruptCoreService;
import xyz.erupt.core.service.EruptModifyService;
import xyz.erupt.core.util.EruptUtil;
import xyz.erupt.core.view.EruptModel;
import xyz.erupt.core.view.R;
import xyz.erupt.test.EruptApplicationTests;
import xyz.erupt.test.model.edit.*;
import xyz.erupt.test.model.erupt.CellEditRowModel;
import xyz.erupt.upms.model.EruptMenu;

import java.math.BigDecimal;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * A refused save names the fields it is about, so the edit form can mark them: a top-level field by
 * its name, a COMBINE's inner field by a dotted path, a sub-table by itself with its first refused row. Every field a step refuses
 * is reported at once, in form order: the field rules, then the declared limits, then DataProxy#validate.
 */
@Transactional
class FieldErrorTest extends EruptApplicationTests {

    @Resource
    private EruptModifyService eruptModifyService;

    @BeforeEach
    void user() {
        MetaContext.register(new MetaUser(1L, "admin", "admin"));
    }

    @AfterEach
    void clear() {
        MetaContext.remove();
    }

    private static EruptModel model(Class<?> clazz) {
        return EruptCoreService.getErupt(clazz.getSimpleName());
    }

    private static String field(Class<?> clazz, JsonObject data) {
        R<Void> result = EruptUtil.validateEruptValue(model(clazz), data);
        assertFalse(result.isSuccess(), data.toString());
        return result.fieldErrors().get(0).getField();
    }

    private String refusedField(Class<?> clazz, JsonObject data) {
        return assertThrows(EruptApiErrorTip.class, () -> eruptModifyService.insertEruptData(model(clazz), data)).r.fieldErrors().get(0).getField();
    }

    private List<String> refusedFields(Class<?> clazz, JsonObject data) {
        return assertThrows(EruptApiErrorTip.class, () -> eruptModifyService.insertEruptData(model(clazz), data))
                .r.fieldErrors().stream().map(R.FieldError::getField).toList();
    }

    @Test
    void topLevelField() {
        assertEquals("name", field(InputModel.class, new JsonObject()));
        assertEquals("name", refusedField(InputModel.class, new JsonObject()));
    }

    @Test
    void combineField() {
        JsonObject data = new JsonObject();
        data.add("detail", new JsonObject());
        assertEquals("detail.name", field(CombineModel.class, data));
    }

    @Test
    void multiFormRow() {
        JsonObject data = new JsonObject();
        data.addProperty("title", "t");
        JsonArray items = new JsonArray();
        JsonObject named = new JsonObject();
        named.addProperty("name", "n");
        items.add(named);
        items.add(new JsonObject());
        data.add("items", items);
        assertEquals("items", field(MultiFormModel.class, data));
    }

    @Test
    void subTableRow() {
        JsonObject data = new JsonObject();
        JsonArray children = new JsonArray();
        children.add(new JsonObject());
        data.add("children", children);
        assertEquals("children", refusedField(TabTableAddModel.class, data));
    }

    @Test
    void declaredLimit() {
        JsonObject data = new JsonObject();
        data.addProperty("age", 151);
        data.addProperty("quantity", 1);
        assertEquals("age", refusedField(NumberModel.class, data));
    }

    private static String refusal(Class<?> clazz, String field, Number value) {
        JsonObject data = new JsonObject();
        data.addProperty(field, value);
        R<Void> result = EruptUtil.validateEruptValue(model(clazz), data);
        return null == result.getErrors() ? null : result.getErrors().stream().filter(e -> field.equals(e.getField())).map(R.FieldError::getMessage).findFirst().orElse(null);
    }

    @Test
    void integerFieldSaysWhatItCannotHold() {
        assertTrue(refusal(NumberModel.class, "age", 2.345).endsWith(I18nTranslate.$translate("erupt.value.integer")));
        assertTrue(refusal(NumberModel.class, "age", 3000000000L).contains(String.valueOf(Integer.MAX_VALUE)));
        assertTrue(refusal(NumberModel.class, "age", -3000000000L).contains(String.valueOf(Integer.MIN_VALUE)));
        assertTrue(refusal(NumberModel.class, "balance", new BigDecimal("1e1000000000")).contains(String.valueOf(Long.MAX_VALUE)));
        assertNull(refusal(NumberModel.class, "age", 2.0));
        assertNull(refusal(NumberModel.class, "balance", 3000000000L), "a long holds it");
        // refused before the record is read for DataProxy#validate, which would throw Gson's own exception
        assertTrue(refusal(EruptMenu.class, "sort", 2.5).endsWith(I18nTranslate.$translate("erupt.value.integer")));
    }

    @Test
    void dataProxyNamesItsField() {
        JsonObject data = new JsonObject();
        data.addProperty("title", "t");
        data.addProperty("status", "PUBLISHED");
        assertEquals("content", field(CellEditRowModel.class, data));
    }

    @Test
    void aRecordLevelErrorNamesNoField() {
        JsonObject data = new JsonObject();
        data.addProperty("name", "n");
        R<Void> result = EruptUtil.validateEruptValue(model(InputModel.class), data);
        assertNull(result.getErrors());
        assertNull(result.fieldErrors().get(0).getField());
    }

    @Test
    void fieldRulesBeforeDeclaredLimits() {
        // a field rule (name required) is reported first; a declared limit (description length) once the rules pass
        JsonObject data = new JsonObject();
        data.addProperty("description", "d".repeat(501));
        assertEquals(List.of("name"), refusedFields(InputModel.class, data));
        data.addProperty("name", "n");
        assertEquals(List.of("description"), refusedFields(InputModel.class, data));
    }

    @Test
    void aSubTableOnceWithItsFirstRefusedRow() {
        JsonObject multi = new JsonObject();
        JsonArray items = new JsonArray();
        items.add(new JsonObject());
        items.add(new JsonObject());
        multi.add("items", items);
        R<Void> result = EruptUtil.validateEruptValue(model(MultiFormModel.class), multi);
        assertEquals(List.of("title", "items"), result.fieldErrors().stream().map(R.FieldError::getField).toList());
        assertTrue(result.getErrors().get(1).getMessage().contains("#1"), "the message names the row");
        assertEquals(result.getErrors().get(0).getMessage(), result.getMessage(), "the prompt shows the first error");

        JsonObject table = new JsonObject();
        JsonArray children = new JsonArray();
        children.add(new JsonObject());
        children.add(new JsonObject());
        table.add("children", children);
        assertEquals(List.of("children"), refusedFields(TabTableAddModel.class, table));
    }

    @Test
    void absentFromOtherResponses() {
        String json = xyz.erupt.core.config.GsonFactory.getGson().toJson(R.ok());
        assertFalse(json.contains("errors"), json);
        assertTrue(json.contains("\"message\":null"), "other nulls are still written: " + json);
        R<Void> refused = R.error(List.of(new R.FieldError("name", "required")));
        assertTrue(xyz.erupt.core.config.GsonFactory.getGson().toJson(refused).contains("\"errors\":[{\"field\":\"name\""));
        // and through a tree, as some callers serialize
        assertFalse(xyz.erupt.core.config.GsonFactory.getGson().toJsonTree(R.ok()).getAsJsonObject().has("errors"));
    }

    @Test
    void dataProxyWaitsForTheFields() {
        JsonObject data = new JsonObject();
        data.addProperty("status", "PUBLISHED");
        assertEquals("title", field(CellEditRowModel.class, data), "the cross-field rule does not run on a refused record");
    }

}
