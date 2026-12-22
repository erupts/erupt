package xyz.erupt.test.designer;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import jakarta.annotation.Resource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import xyz.erupt.annotation.query.Condition;
import xyz.erupt.annotation.query.Sort;
import xyz.erupt.annotation.sub_field.EditType;
import xyz.erupt.annotation.sub_field.sub_edit.DateType;
import xyz.erupt.core.context.MetaContext;
import xyz.erupt.core.context.MetaUser;
import xyz.erupt.annotation.config.QueryExpression;
import xyz.erupt.annotation.query.Direction;
import xyz.erupt.core.service.EruptCoreService;
import xyz.erupt.core.service.EruptModifyService;
import xyz.erupt.core.service.PreEruptDataService;
import xyz.erupt.core.view.EruptModel;
import xyz.erupt.core.view.Page;
import xyz.erupt.core.invoke.DataProcessorManager;
import xyz.erupt.core.query.EruptQuery;
import xyz.erupt.core.util.EruptUtil;
import xyz.erupt.designer.pojo.DesignerForm;
import xyz.erupt.core.util.TypeUtil;
import xyz.erupt.core.view.EruptFieldModel;
import xyz.erupt.designer.service.EruptDesignerService;
import xyz.erupt.excel.controller.EruptExcelController;
import xyz.erupt.excel.service.EruptExcelService;
import xyz.erupt.core.extend.ExtendColumn;
import xyz.erupt.core.extend.ExtendColumnType;
import xyz.erupt.core.extend.ExtendStore;
import xyz.erupt.jpa.service.EruptExtendColumnService;
import xyz.erupt.test.EruptApplicationTests;
import xyz.erupt.test.model.extend.ExtendCustomer;

import java.math.BigDecimal;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Fields added to a code model at runtime, end to end: given columns of their own
 * ({@link EruptExtendColumnService}) and folded into the model ({@link EruptCoreService#extendErupt}),
 * they work like annotated ones through the real add / edit / cell / list / detail pipeline.
 * Which fields a model gets, and their columns' names, is erupt-iam's to decide.
 */
public class ExtendFieldsTest extends EruptApplicationTests {

    private static final String ERUPT = ExtendCustomer.class.getSimpleName();

    @Resource
    private EruptDesignerService eruptDesignerService;

    @Resource
    private EruptExtendColumnService extendColumnService;

    @Resource
    private EruptModifyService eruptModifyService;

    @Resource
    private PreEruptDataService preEruptDataService;

    @Resource
    private EruptExcelController excelController;

    @Resource
    private EruptExcelService excelService;

    @BeforeEach
    void user() {
        MetaContext.register(new MetaUser(1L, "admin", "admin"));
    }

    @AfterEach
    void clear() {
        MetaContext.remove();
    }

    @Test
    void addingAColumnCostsWhatTheDatabaseMakesOfIt() {
        assertEquals(ExtendStore.Cost.REWRITE, EruptExtendColumnService.addCost("MySQL", "5.7.44-log"));
        assertEquals(ExtendStore.Cost.REWRITE, EruptExtendColumnService.addCost("MySQL", "8.0.11"));
        assertEquals(ExtendStore.Cost.METADATA, EruptExtendColumnService.addCost("MySQL", "8.0.12"));
        assertEquals(ExtendStore.Cost.METADATA, EruptExtendColumnService.addCost("MySQL", "8.4.3"));
        // MariaDB behind the MySQL driver
        assertEquals(ExtendStore.Cost.METADATA, EruptExtendColumnService.addCost("MySQL", "5.5.5-10.6.12-MariaDB"));
        assertEquals(ExtendStore.Cost.REWRITE, EruptExtendColumnService.addCost("MariaDB", "10.2.44-MariaDB"));
        assertEquals(ExtendStore.Cost.METADATA, EruptExtendColumnService.addCost("PostgreSQL", "16.4"));
        assertEquals(ExtendStore.Cost.UNKNOWN, EruptExtendColumnService.addCost("H2", "2.2.224 (2023-09-17)"));
    }

    @Test
    void addedFieldsWorkLikeAnnotatedOnes() {
        String source = "x_1", budget = "x_2", sign = "x_3";
        Map<String, ExtendColumnType> columns = new LinkedHashMap<>();
        columns.put(source, ExtendColumnType.TEXT);
        columns.put(budget, ExtendColumnType.DECIMAL);
        columns.put(sign, ExtendColumnType.DATE);
        this.extend(columns, field(source, "Source", EditType.CHOICE, null),
                field(budget, "Budget", EditType.NUMBER, "BigDecimal"),
                field(sign, "Sign Date", EditType.DATE, null));
        // the table's columns: the entity's are mapped, the added ones free to bind with the kind they were added as
        Map<String, ExtendColumn> stored = new HashMap<>();
        extendColumnService.columns(ExtendCustomer.class).forEach(it -> stored.put(it.name(), it));
        assertTrue(stored.get("id").mapped(), stored.toString());
        assertFalse(stored.get(budget).mapped());
        assertEquals(ExtendColumnType.DECIMAL, stored.get(budget).type());
        assertTrue(ExtendColumnType.DATE.reads(stored.get(sign).type()));
        assertTrue(ExtendColumnType.TEXT.reads(stored.get(source).type()));
        // adding costs something on a table; what exactly is the database's to say
        assertNotEquals(ExtendStore.Cost.NONE, extendColumnService.store(ExtendCustomer.class).addCost());
        EruptModel model = EruptCoreService.getErupt(ERUPT);
        assertTrue(model.getEruptFieldMap().get(budget).isExtend());

        // add and edit through the real pipeline
        Object a = eruptModifyService.insertEruptData(model, row(null, "Acme", source, "fair", budget, "120.5", sign, "2026-12-01"));
        eruptModifyService.insertEruptData(model, row(null, "Beta", source, "web", budget, "30", sign, "2026-11-01"));
        eruptModifyService.updateEruptData(model, row(a, "Acme Ltd", source, "fair", budget, "300", sign, "2026-12-02"));
        Map<String, Object> detail = preEruptDataService.getEruptData(model, a.toString(), false);
        assertEquals("Acme Ltd", detail.get("name"));
        assertEquals(0, new BigDecimal("300").compareTo((BigDecimal) detail.get(budget)));
        assertEquals("2026-12-02", detail.get(sign).toString());

        // a single cell of an added field
        eruptModifyService.updateEruptCell(model, a.toString(), source, new JsonPrimitive("phone"));
        assertEquals("phone", preEruptDataService.getEruptData(model, a.toString(), false).get(source));

        // list: search and sort on added fields
        Page page = list(model, List.of(new Condition(budget, List.of(100, 1000), QueryExpression.RANGE)), null);
        assertEquals(1, page.getList().size());
        assertEquals("Acme Ltd", page.getList().iterator().next().get("name"));
        page = list(model, List.of(new Condition(source, "web", QueryExpression.EQ)), null);
        assertEquals("Beta", page.getList().iterator().next().get("name"));
        page = list(model, List.of(), new Sort(budget, Direction.ASC));
        List<Object> order = page.getList().stream().map(it -> it.get("name")).toList();
        assertTrue(order.indexOf("Beta") < order.indexOf("Acme Ltd"), order.toString());

        // a field that leaves the model leaves its column and data in the table
        this.extend(columns, field(source, "Source", EditType.CHOICE, null));
        model = EruptCoreService.getErupt(ERUPT);
        assertNull(model.getEruptFieldMap().get(budget));
        assertNotNull(model.getEruptFieldMap().get(source));
        assertTrue(extendColumnService.columns(ExtendCustomer.class).stream().anyMatch(it -> budget.equals(it.name())));
        assertEquals("phone", preEruptDataService.getEruptData(model, a.toString(), false).get(source));
    }

    @Test
    void importWritesAddedFieldsAndLongTextHasNoLength() throws Exception {
        String source = "x_1", note = "x_4";
        Map<String, ExtendColumnType> columns = new LinkedHashMap<>();
        columns.put(source, ExtendColumnType.TEXT);
        columns.put(note, ExtendColumnType.LONG_TEXT);
        this.extend(columns, field(source, "Source", EditType.CHOICE, null), field(note, "Note", EditType.TEXTAREA, null));
        EruptModel model = EruptCoreService.getErupt(ERUPT);
        String longNote = "n".repeat(9000);

        // rows as the import file gives them: edit title → cell text
        excelController.importRecords(model, excelService.records(model, List.of(
                Map.of("Name", "Gamma Import", "Source", "phone", "Note", longNote),
                Map.of("Name", "Delta Import", "Source", "fair"))));
        Map<Object, Map<String, Object>> byName = new HashMap<>();
        list(model, List.of(), null).getList().forEach(it -> byName.put(it.get("name"), it));
        assertEquals("phone", byName.get("Gamma Import").get(source));
        assertEquals("fair", byName.get("Delta Import").get(source));
        assertNull(byName.get("Delta Import").get(note));

        // the long text is read back whole, in the list and in the record
        Object id = byName.get("Gamma Import").get("id");
        assertEquals(longNote, byName.get("Gamma Import").get(note));
        assertEquals(longNote, preEruptDataService.getEruptData(model, id.toString(), false).get(note));
        eruptModifyService.updateEruptCell(model, id.toString(), note, new JsonPrimitive(longNote + "!"));
        assertEquals(longNote + "!", preEruptDataService.getEruptData(model, id.toString(), false).get(note));
    }

    // gives the model these fields, each in the column of its name (what erupt-iam does on publish)
    private void extend(Map<String, ExtendColumnType> columns, DesignerForm.DesignerField... fields) {
        extendColumnService.addColumns(ExtendCustomer.class, columns);
        DesignerForm carrier = form(fields);
        carrier.setClassName(ERUPT + "Extend");
        List<EruptFieldModel> models = new ArrayList<>();
        for (EruptFieldModel field : eruptDesignerService.toEruptModel(carrier, it -> columns.get(it.getFieldName()).getJavaType(), 100000).getEruptFieldModels()) {
            if (!columns.containsKey(field.getFieldName())) continue;
            String simpleName = field.getField().getType().getSimpleName();
            field.setFieldReturnName(TypeUtil.isNumberType(simpleName) ? EruptFieldModel.NUMBER : simpleName);
            models.add(field);
        }
        EruptCoreService.extendErupt(ERUPT, models);
    }

    private Page list(EruptModel model, List<Condition> conditions, Sort sort) {
        // the store's list query itself: the hql the page's search and sort turn into
        EruptQuery query = EruptQuery.builder()
                .conditions(EruptUtil.geneEruptSearchCondition(model, new ArrayList<>(conditions)))
                .sort(null == sort ? null : List.of(sort)).build();
        return DataProcessorManager.getEruptDataProcessor(model.getClazz()).queryList(model, new Page(1, 50), query);
    }

    private static JsonObject row(Object id, String name, String... extend) {
        JsonObject row = new JsonObject();
        if (null != id) row.addProperty("id", id.toString());
        row.addProperty("name", name);
        for (int i = 0; i < extend.length; i += 2) row.addProperty(extend[i], extend[i + 1]);
        return row;
    }

    private static DesignerForm form(DesignerForm.DesignerField... fields) {
        DesignerForm form = new DesignerForm();
        form.setFields(new ArrayList<>(Arrays.asList(fields)));
        return form;
    }

    private static DesignerForm.DesignerField field(String name, String title, EditType type, String fieldType) {
        DesignerForm.DesignerField field = new DesignerForm.DesignerField();
        field.setFieldName(name);
        field.setFieldType(fieldType);
        JsonObject edit = new JsonObject();
        edit.addProperty("title", title);
        edit.addProperty("type", type.name());
        JsonObject search = new JsonObject();
        search.addProperty("value", true);
        edit.add("search", search);
        if (EditType.CHOICE == type) {
            JsonObject choiceType = new JsonObject();
            JsonArray vl = new JsonArray();
            for (String v : List.of("fair", "web", "phone")) {
                JsonObject it = new JsonObject();
                it.addProperty("value", v);
                it.addProperty("label", v);
                vl.add(it);
            }
            choiceType.add("vl", vl);
            edit.add("choiceType", choiceType);
        }
        if (EditType.DATE == type) {
            JsonObject dateType = new JsonObject();
            dateType.addProperty("type", DateType.Type.DATE.name());
            edit.add("dateType", dateType);
        }
        field.setEdit(edit);
        JsonObject view = new JsonObject();
        view.addProperty("title", title);
        view.addProperty("sortable", true);
        field.setView(view);
        return field;
    }

}
