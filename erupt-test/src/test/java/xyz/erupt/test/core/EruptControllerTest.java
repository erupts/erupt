package xyz.erupt.test.core;

import jakarta.annotation.Resource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.core.type.filter.AnnotationTypeFilter;
import org.springframework.core.type.filter.TypeFilter;
import org.springframework.http.*;
import xyz.erupt.annotation.Erupt;
import xyz.erupt.core.util.EruptSpringUtil;
import xyz.erupt.core.util.SecretUtil;
import xyz.erupt.test.EruptApplicationTests;
import xyz.erupt.test.model.edit.AutoCompleteModel;
import xyz.erupt.test.model.edit.ChoiceModel;
import xyz.erupt.test.model.edit.MultiFormModel;
import xyz.erupt.test.model.edit.TabTableAddModel;
import xyz.erupt.test.model.erupt.AuthVerifyModel;
import xyz.erupt.test.model.erupt.BatchEditOffModel;
import xyz.erupt.test.model.erupt.CellEditOffModel;
import xyz.erupt.test.model.erupt.CellEditRowModel;
import xyz.erupt.test.model.erupt.RowOperationModel;
import xyz.erupt.upms.prop.EruptAppProp;
import xyz.erupt.upms.prop.EruptUpmsProp;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.*;

/**
 * HTTP integration tests for all Controllers under erupt-core.
 * Batch-drives Build / Data / Component endpoints using all models found via package scan,
 * and validates the full HTTP CRUD flow for representative models.
 */
public class EruptControllerTest extends EruptApplicationTests {

    @Autowired
    private TestRestTemplate rest;

    @Resource
    private EruptUpmsProp eruptUpmsProp;

    @Resource
    private EruptAppProp eruptAppProp;

    private static final String MODEL_PACKAGE = "xyz.erupt.test.model";
    private HttpHeaders authHeaders;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        String account = eruptUpmsProp.getDefaultAccount();
        String pwd = eruptUpmsProp.getDefaultPassword();
        if (eruptAppProp.getPwdTransferEncrypt()) {
            pwd = SecretUtil.encodeSecret(pwd, 3);
        }
        Map<String, String> loginBody = Map.of("account", account, "pwd", pwd);
        ResponseEntity<Map> resp = rest.postForEntity("/erupt-api/login", loginBody, Map.class);
        assertEquals(HttpStatus.OK, resp.getStatusCode(), "login must succeed");
        Map<String, Object> body = resp.getBody();
        assertNotNull(body);
        assertTrue((Boolean) body.get("pass"), "login pass must be true");
        String token = (String) body.get("token");
        assertNotNull(token, "token must not be null after login");

        authHeaders = new HttpHeaders();
        authHeaders.set("token", token);
        authHeaders.setContentType(MediaType.APPLICATION_JSON);
    }

    // ─── Helpers ──────────────────────────────────────────────────────────────

    private List<Class<?>> scanModelClasses() {
        List<Class<?>> list = new ArrayList<>();
        EruptSpringUtil.scannerPackage(new String[]{MODEL_PACKAGE},
                new TypeFilter[]{new AnnotationTypeFilter(Erupt.class)}, list::add);
        return list;
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> getBody(ResponseEntity<Map> resp) {
        assertNotNull(resp.getBody());
        return resp.getBody();
    }

    private ResponseEntity<Map> get(String path) {
        return rest.exchange(path, HttpMethod.GET, new HttpEntity<>(authHeaders), Map.class);
    }

    private ResponseEntity<Map> post(String path, Object body) {
        return rest.exchange(path, HttpMethod.POST, new HttpEntity<>(body, authHeaders), Map.class);
    }

    private ResponseEntity<List> postList(String path, Object body) {
        return rest.exchange(path, HttpMethod.POST, new HttpEntity<>(body, authHeaders), List.class);
    }

    // ─── EruptApi ─────────────────────────────────────────────────────────────

    @Test
    void testVersion() {
        ResponseEntity<String> resp = rest.exchange(
                "/erupt-api/version", HttpMethod.GET, new HttpEntity<>(authHeaders), String.class);
        assertEquals(HttpStatus.OK, resp.getStatusCode());
        assertNotNull(resp.getBody());
    }

    // ─── EruptBuildController ─────────────────────────────────────────────────

    /**
     * Batch-calls /erupt-api/build/{erupt} for all @Erupt models
     * and verifies 200 + non-null eruptModel.
     */
    @Test
    void testBuildAllModels() {
        for (Class<?> clazz : scanModelClasses()) {
            String name = clazz.getSimpleName();
            ResponseEntity<Map> resp = get("/erupt-api/build/" + name);
            assertEquals(HttpStatus.OK, resp.getStatusCode(), name + ": build must return 200");
            Map<String, Object> body = getBody(resp);
            assertNotNull(body.get("eruptModel"), name + ": build response must contain eruptModel");
        }
    }

    /**
     * Verifies /erupt-api/build/{erupt}/{field} returns the sub-build correctly for models with a @ManyToOne field.
     */
    @Test
    void testBuildByField() {
        // TabTableAddModel has a @OneToMany field 'children' → RefTargetModel
        String erupt = TabTableAddModel.class.getSimpleName();
        ResponseEntity<Map> resp = get("/erupt-api/build/" + erupt + "/children");
        assertEquals(HttpStatus.OK, resp.getStatusCode());
        assertNotNull(getBody(resp).get("eruptModel"));
    }

    // ─── EruptDataController ─────────────────────────────────────────────────

    /**
     * Batch-calls POST /erupt-api/data/table/{erupt} for all models
     * and verifies 200 + non-null list (empty table is valid).
     */
    @Test
    void testTableQueryAllModels() {
        String body = """
                {"pageIndex":1,"pageSize":10}
                """;
        for (Class<?> clazz : scanModelClasses()) {
            String name = clazz.getSimpleName();
            ResponseEntity<Map> resp = post("/erupt-api/data/table/" + name, body);
            assertEquals(HttpStatus.OK, resp.getStatusCode(), name + ": table query must return 200");
            Map<String, Object> respBody = getBody(resp);
            // LinkTree models with dependNode=true may return null list until a node is selected — that is valid
            assertTrue(respBody.containsKey("list") || respBody.containsKey("total"),
                    name + ": table query response must be a Page object");
        }
    }

    /**
     * Batch-calls GET /erupt-api/data/init-value/{erupt} for all models
     * and verifies 200 + Map response.
     */
    @Test
    void testInitValueAllModels() {
        for (Class<?> clazz : scanModelClasses()) {
            String name = clazz.getSimpleName();
            ResponseEntity<Map> resp = get("/erupt-api/data/init-value/" + name);
            assertEquals(HttpStatus.OK, resp.getStatusCode(), name + ": init-value must return 200");
        }
    }

    /**
     * Verifies GET /erupt-api/data/{erupt}/{id} returns 200 + non-null fields for an existing record.
     * (The framework currently returns 500 for a non-existent id; test the happy path here using a known record.)
     */
    @Test
    @SuppressWarnings("unchecked")
    void testGetByIdFound() {
        // Add a record first, then GET
        String erupt = AuthVerifyModel.class.getSimpleName();
        String key = "getbyid-" + System.nanoTime();
        post("/erupt-api/data/modify/" + erupt, "{\"key\":\"" + key + "\",\"value\":\"v\"}");
        Long id = findIdByName(erupt, key, "key");
        assertNotNull(id, "prerequisite: record must be added");

        ResponseEntity<Map> resp = get("/erupt-api/data/" + erupt + "/" + id);
        assertEquals(HttpStatus.OK, resp.getStatusCode(), "getById must return 200 for existing record");
        assertEquals(key, getBody(resp).get("key"));
    }

    /**
     * POST /erupt-api/data/batch/{erupt} answers the records of the ids asked for, in that order, each as
     * GET /erupt-api/data/{erupt}/{id} would; a batch naming a record that does not exist is refused whole.
     */
    @Test
    @SuppressWarnings("unchecked")
    void testGetByIds() {
        String erupt = AuthVerifyModel.class.getSimpleName();
        String key = "getbyids-" + System.nanoTime();
        post("/erupt-api/data/modify/" + erupt, "{\"key\":\"" + key + "-a\",\"value\":\"v\"}");
        post("/erupt-api/data/modify/" + erupt, "{\"key\":\"" + key + "-b\",\"value\":\"v\"}");
        Long a = findIdByName(erupt, key + "-a", "key");
        Long b = findIdByName(erupt, key + "-b", "key");
        assertNotNull(a, "prerequisite: record must be added");
        assertNotNull(b, "prerequisite: record must be added");

        ResponseEntity<List> resp = postList("/erupt-api/data/batch/" + erupt, "[" + b + "," + a + "]");
        assertEquals(HttpStatus.OK, resp.getStatusCode());
        List<Map<String, Object>> rows = resp.getBody();
        assertEquals(2, rows.size());
        assertEquals(key + "-b", rows.get(0).get("key"));
        assertEquals(key + "-a", rows.get(1).get("key"));

        assertNotEquals(HttpStatus.OK, post("/erupt-api/data/batch/" + erupt, "[" + a + "," + Long.MAX_VALUE + "]").getStatusCode());
    }

    // ─── EruptModifyController — Full HTTP CRUD ───────────────────────────────

    /**
     * Full HTTP CRUD walkthrough for AuthVerifyModel (authVerify=false, no permission intercept):
     * Add → TableQuery(find id) → GET by id → Update → Delete → TableQuery(verify gone).
     */
    @Test
    @SuppressWarnings("unchecked")
    void testHttpCrudInputModel() {
        String erupt = AuthVerifyModel.class.getSimpleName();
        String uniqueName = "ctrl-test-" + System.nanoTime();

        // ① Add
        String addBody = """
                {"key":"%s","value":"v","description":"desc"}
                """.formatted(uniqueName);
        ResponseEntity<Map> addResp = post("/erupt-api/data/modify/" + erupt, addBody);
        assertEquals(HttpStatus.OK, addResp.getStatusCode(), "add must return 200");
        assertTrue((Boolean) getBody(addResp).get("success"), "add must succeed");

        // ② Find id via table query
        Long id = findIdByName(erupt, uniqueName, "key");
        assertNotNull(id, "must find persisted record after add");

        // ③ GET by id
        ResponseEntity<Map> getResp = get("/erupt-api/data/" + erupt + "/" + id);
        assertEquals(HttpStatus.OK, getResp.getStatusCode(), "getById must return 200");
        assertEquals(uniqueName, getBody(getResp).get("key"), "key must match");

        // ④ Update
        String updateBody = """
                {"id":%d,"key":"%s-updated","value":"v2"}
                """.formatted(id, uniqueName);
        ResponseEntity<Map> updateResp = post("/erupt-api/data/modify/" + erupt + "/update", updateBody);
        assertEquals(HttpStatus.OK, updateResp.getStatusCode(), "update must return 200");
        assertTrue((Boolean) getBody(updateResp).get("success"), "update must succeed");

        // ⑤ Verify update persisted
        ResponseEntity<Map> getResp2 = get("/erupt-api/data/" + erupt + "/" + id);
        assertEquals(uniqueName + "-updated", getBody(getResp2).get("key"), "key must reflect update");

        // ⑥ Delete
        String deleteBody = "[" + id + "]";
        ResponseEntity<Map> deleteResp = post("/erupt-api/data/modify/" + erupt + "/delete", deleteBody);
        assertEquals(HttpStatus.OK, deleteResp.getStatusCode(), "delete must return 200");
        assertTrue((Boolean) getBody(deleteResp).get("success"), "delete must succeed");

        // ⑦ Verify gone
        assertNull(findIdByName(erupt, uniqueName + "-updated", "key"),
                "record must not be found after delete");
    }

    /**
     * A change an EruptModifyGate takes over does not reach the table: the answer is INFO with the gate's
     * message in a dialog, so the frontend does not report it as done; other models are not affected.
     */
    @Test
    @SuppressWarnings("unchecked")
    void aChangeAGateTakesOverLeavesTheTableUntouched() {
        String erupt = AuthVerifyModel.class.getSimpleName();
        String name = "gate-test-" + System.nanoTime();
        post("/erupt-api/data/modify/" + erupt, "{\"key\":\"" + name + "\",\"value\":\"v\"}");
        Long id = findIdByName(erupt, name, "key");
        assertNotNull(id, "the gate lets a change through while it is not asked to take over");

        StandInModifyGate.TAKEN.clear();
        StandInModifyGate.takeOver = erupt;
        try {
            Map<String, Object> add = getBody(post("/erupt-api/data/modify/" + erupt, "{\"key\":\"" + name + "-2\",\"value\":\"v\"}"));
            assertEquals("INFO", add.get("status"));
            assertEquals("DIALOG", add.get("promptWay"));
            assertEquals(StandInModifyGate.MESSAGE, add.get("message"));
            assertNull(findIdByName(erupt, name + "-2", "key"), "a taken-over insert must not be written");

            Map<String, Object> update = getBody(post("/erupt-api/data/modify/" + erupt + "/update",
                    "{\"id\":" + id + ",\"key\":\"" + name + "-updated\",\"value\":\"v2\"}"));
            assertEquals("INFO", update.get("status"));
            assertEquals(name, getBody(get("/erupt-api/data/" + erupt + "/" + id)).get("key"), "a taken-over update must not be written");

            Map<String, Object> delete = getBody(post("/erupt-api/data/modify/" + erupt + "/delete", "[" + id + "]"));
            assertEquals("INFO", delete.get("status"));
            assertNotNull(findIdByName(erupt, name, "key"), "a taken-over delete must not remove the row");

            assertEquals(List.of("add", "update", "delete:1"), StandInModifyGate.TAKEN);

            // the model's power is checked before any gate is asked
            StandInModifyGate.takeOver = CellEditOffModel.class.getSimpleName();
            StandInModifyGate.TAKEN.clear();
            post("/erupt-api/data/modify/NoSuchModel", "{}");
            assertTrue(StandInModifyGate.TAKEN.isEmpty());
        } finally {
            StandInModifyGate.takeOver = null;
        }
        // back to the table once the gate steps aside
        assertTrue((Boolean) getBody(post("/erupt-api/data/modify/" + erupt + "/delete", "[" + id + "]")).get("success"));
        assertNull(findIdByName(erupt, name, "key"));
    }

    /**
     * In-table cell editing: one field of one row is updated without submitting the whole form,
     * every other field is left untouched, and the same validation rules still apply.
     */
    @Test
    @SuppressWarnings("unchecked")
    void testHttpUpdateCell() {
        String erupt = AuthVerifyModel.class.getSimpleName();
        String uniqueName = "cell-test-" + System.nanoTime();
        post("/erupt-api/data/modify/" + erupt,
                """
                        {"key":"%s","value":"v","description":"desc"}
                        """.formatted(uniqueName));
        Long id = findIdByName(erupt, uniqueName, "key");
        assertNotNull(id, "must find persisted record after add");

        // ① patch one field
        ResponseEntity<Map> resp = post("/erupt-api/data/modify/" + erupt + "/update-cell",
                """
                        {"id":"%d","field":"value","value":"v2"}
                        """.formatted(id));
        assertEquals(HttpStatus.OK, resp.getStatusCode(), "update-cell must return 200");
        assertTrue((Boolean) getBody(resp).get("success"), "update-cell must succeed");

        // ② only that field changed
        Map<String, Object> row = getBody(get("/erupt-api/data/" + erupt + "/" + id));
        assertEquals("v2", row.get("value"), "patched field must be updated");
        assertEquals(uniqueName, row.get("key"), "untouched field must keep its value");
        assertEquals("desc", row.get("description"), "untouched field must keep its value");

        // ③ a required field still cannot be emptied through a cell edit
        ResponseEntity<Map> blank = post("/erupt-api/data/modify/" + erupt + "/update-cell",
                """
                        {"id":"%d","field":"value","value":""}
                        """.formatted(id));
        assertFalse((Boolean) getBody(blank).get("success"), "notNull must still be enforced");
        assertEquals("v2", getBody(get("/erupt-api/data/" + erupt + "/" + id)).get("value"),
                "rejected cell edit must not persist");

        // ④ unknown field is rejected
        assertCellRejected(post("/erupt-api/data/modify/" + erupt + "/update-cell",
                """
                        {"id":"%d","field":"notAField","value":"x"}
                        """.formatted(id)), "unknown field must be rejected");

        // ⑤ a row the caller cannot see (here: does not exist) is rejected
        assertCellRejected(post("/erupt-api/data/modify/" + erupt + "/update-cell",
                """
                        {"id":"99999999","field":"value","value":"x"}
                        """), "missing row must be rejected");

        // ⑥ a field that opted out stays form-only, even though the model allows cell editing
        assertCellRejected(post("/erupt-api/data/modify/" + erupt + "/update-cell",
                """
                        {"id":"%d","field":"locked","value":"x"}
                        """.formatted(id)), "a field with cellEdit = false must be rejected");

        // ⑦ a field the form renders read-only is refused, even though allowChange leaves the
        // form endpoint able to set it
        assertCellRejected(post("/erupt-api/data/modify/" + erupt + "/update-cell",
                """
                        {"id":"%d","field":"frozen","value":"x"}
                        """.formatted(id)), "a readonly field must be rejected");

        // ⑧ a model that opted out rejects the request outright
        assertCellRejected(post("/erupt-api/data/modify/" + CellEditOffModel.class.getSimpleName() + "/update-cell",
                """
                        {"id":"1","field":"name","value":"x"}
                        """), "a model with cellEdit = false must be rejected");

        post("/erupt-api/data/modify/" + erupt + "/delete", "[" + id + "]");
    }

    /**
     * Batch editing: one field of every selected row is set to the same value, each row through
     * the cell edit pipeline, and the whole batch rolls back when any row is rejected.
     */
    @Test
    @SuppressWarnings("unchecked")
    void testHttpUpdateCells() {
        String erupt = AuthVerifyModel.class.getSimpleName();
        String prefix = "cells-test-" + System.nanoTime();
        List<Long> ids = new ArrayList<>();
        for (int i = 0; i < 3; i++) {
            post("/erupt-api/data/modify/" + erupt,
                    """
                            {"key":"%s-%d","value":"v","description":"desc"}
                            """.formatted(prefix, i));
            Long id = findIdByName(erupt, prefix + "-" + i, "key");
            assertNotNull(id, "must find persisted record after add");
            ids.add(id);
        }
        String idList = ids.stream().map(String::valueOf).collect(Collectors.joining("\",\"", "[\"", "\"]"));

        // ① every selected row gets the value, nothing else changes
        ResponseEntity<Map> resp = post("/erupt-api/data/modify/" + erupt + "/update-cells",
                """
                        {"ids":%s,"field":"value","value":"v2"}
                        """.formatted(idList));
        assertEquals(HttpStatus.OK, resp.getStatusCode(), "update-cells must return 200");
        assertTrue((Boolean) getBody(resp).get("success"), "update-cells must succeed");
        for (int i = 0; i < ids.size(); i++) {
            Map<String, Object> row = getBody(get("/erupt-api/data/" + erupt + "/" + ids.get(i)));
            assertEquals("v2", row.get("value"), "patched field must be updated on every row");
            assertEquals(prefix + "-" + i, row.get("key"), "untouched field must keep its value");
        }

        // ② one missing row rejects the batch and rolls back the rows before it
        assertCellRejected(post("/erupt-api/data/modify/" + erupt + "/update-cells",
                """
                        {"ids":["%d","99999999","%d"],"field":"value","value":"v3"}
                        """.formatted(ids.get(0), ids.get(1))), "a batch with a missing row must be rejected");
        assertEquals("v2", getBody(get("/erupt-api/data/" + erupt + "/" + ids.get(0))).get("value"),
                "a rejected batch must not keep the rows saved before the failure");

        // ③ the field rules of a cell edit apply to a batch too
        assertCellRejected(post("/erupt-api/data/modify/" + erupt + "/update-cells",
                """
                        {"ids":%s,"field":"locked","value":"x"}
                        """.formatted(idList)), "a field with cellEdit = false must be rejected");

        // ④ an empty selection is rejected
        assertCellRejected(post("/erupt-api/data/modify/" + erupt + "/update-cells",
                """
                        {"ids":[],"field":"value","value":"x"}
                        """), "an empty batch must be rejected");

        // ⑤ a model that opted out rejects the request outright, even though it still allows cell editing
        assertCellRejected(post("/erupt-api/data/modify/" + BatchEditOffModel.class.getSimpleName() + "/update-cells",
                """
                        {"ids":["1"],"field":"name","value":"x"}
                        """), "a model with batchEdit = false must be rejected");

        post("/erupt-api/data/modify/" + erupt + "/delete", idList);
    }

    /**
     * A single cell is validated as a whole row: the rules of every other field and
     * DataProxy#validate run against the stored row patched with the new value, so a cell edit
     * cannot slip past a cross-field rule that no single field violates on its own.
     */
    @Test
    @SuppressWarnings("unchecked")
    void testHttpUpdateCellValidatesWholeRow() {
        String erupt = CellEditRowModel.class.getSimpleName();
        String uniqueTitle = "cell-row-" + System.nanoTime();
        // the row starts out consistent: DRAFT needs no content
        post("/erupt-api/data/modify/" + erupt,
                """
                        {"title":"%s","content":"","status":"DRAFT"}
                        """.formatted(uniqueTitle));
        Long id = findIdByName(erupt, uniqueTitle, "title");
        assertNotNull(id, "must find persisted record after add");

        // ① publishing while content is blank breaks a rule that neither field breaks alone
        assertCellRejected(post("/erupt-api/data/modify/" + erupt + "/update-cell",
                """
                        {"id":"%d","field":"status","value":"PUBLISHED"}
                        """.formatted(id)), "DataProxy#validate must run on a cell edit");
        assertEquals("DRAFT", getBody(get("/erupt-api/data/" + erupt + "/" + id)).get("status"),
                "rejected cell edit must not persist");

        // ② the same patch is accepted once the row as a whole satisfies the rule
        ResponseEntity<Map> filled = post("/erupt-api/data/modify/" + erupt + "/update-cell",
                """
                        {"id":"%d","field":"content","value":"body"}
                        """.formatted(id));
        assertTrue((Boolean) getBody(filled).get("success"), "unrelated cell edit must succeed");
        ResponseEntity<Map> published = post("/erupt-api/data/modify/" + erupt + "/update-cell",
                """
                        {"id":"%d","field":"status","value":"PUBLISHED"}
                        """.formatted(id));
        assertTrue((Boolean) getBody(published).get("success"), "consistent cell edit must succeed");
        assertEquals("PUBLISHED", getBody(get("/erupt-api/data/" + erupt + "/" + id)).get("status"),
                "accepted cell edit must persist");

        // ③ the patched field keeps its own rules on top of the whole-row ones
        assertCellRejected(post("/erupt-api/data/modify/" + erupt + "/update-cell",
                """
                        {"id":"%d","field":"title","value":" "}
                        """.formatted(id)), "notNull of the patched field must still be enforced");

        post("/erupt-api/data/modify/" + erupt + "/delete", "[" + id + "]");
    }

    // rejected means: not an HTTP 200 carrying success = true
    @SuppressWarnings("unchecked")
    private void assertCellRejected(ResponseEntity<Map> resp, String message) {
        assertTrue(resp.getStatusCode() != HttpStatus.OK
                || !Boolean.TRUE.equals(getBody(resp).get("success")), message);
    }

    /**
     * A required MULTI_FORM field rejects an empty block list (the frontend submits [] when
     * no block was added), and each block is validated against the child model.
     */
    @Test
    void testRequiredMultiFormValidation() {
        String erupt = MultiFormModel.class.getSimpleName();
        String title = "mf-" + System.nanoTime();

        ResponseEntity<Map> empty = post("/erupt-api/data/modify/" + erupt, "{\"title\":\"" + title + "\",\"items\":[]}");
        assertEquals(HttpStatus.OK, empty.getStatusCode());
        assertFalse((Boolean) getBody(empty).get("success"), "an empty required MULTI_FORM must be rejected");
        assertTrue(String.valueOf(getBody(empty).get("message")).startsWith("Items"), "message must name the field");

        ResponseEntity<Map> missing = post("/erupt-api/data/modify/" + erupt, "{\"title\":\"" + title + "\"}");
        assertFalse((Boolean) getBody(missing).get("success"), "an absent required MULTI_FORM must be rejected");

        ResponseEntity<Map> badChild = post("/erupt-api/data/modify/" + erupt, "{\"title\":\"" + title + "\",\"items\":[{}]}");
        assertFalse((Boolean) getBody(badChild).get("success"), "a block missing a required child field must be rejected");
        assertTrue(String.valueOf(getBody(badChild).get("message")).contains("#1"), "message must point at the block");

        ResponseEntity<Map> ok = post("/erupt-api/data/modify/" + erupt,
                "{\"title\":\"" + title + "\",\"items\":[{\"name\":\"child\"}]}");
        assertEquals(HttpStatus.OK, ok.getStatusCode());
        assertTrue((Boolean) getBody(ok).get("success"), "a filled block must pass: " + getBody(ok).get("message"));
    }

    /**
     * Tests RowOperation execution in BUTTON mode for RowOperationModel via HTTP.
     */
    @Test
    void testRowOperationExec() {
        String erupt = RowOperationModel.class.getSimpleName();
        String body = """
                {"param":null,"ids":[]}
                """;
        ResponseEntity<Map> resp = post("/erupt-api/data/" + erupt + "/operator/import", body);
        // Either 200 success or 200 with error message — must not be 500
        assertNotEquals(HttpStatus.INTERNAL_SERVER_ERROR, resp.getStatusCode(),
                "rowOperation exec must not return 500");
    }

    // ─── EruptComponentController ─────────────────────────────────────────────

    /**
     * Calls GET /erupt-api/comp/choice-item/{erupt}/{field} for all static VL fields in ChoiceModel
     * and verifies 200 + non-empty list.
     */
    @Test
    void testChoiceItemAllFields() {
        String erupt = ChoiceModel.class.getSimpleName();
        for (String field : List.of("status", "priority", "level", "gender")) {
            ResponseEntity<List> resp = rest.exchange(
                    "/erupt-api/comp/choice-item/" + erupt + "/" + field,
                    HttpMethod.GET,
                    new HttpEntity<>(authHeaders),
                    List.class);
            assertEquals(HttpStatus.OK, resp.getStatusCode(), field + ": choice-item must return 200");
            assertNotNull(resp.getBody(), field + ": choice-item list must not be null");
            assertFalse(resp.getBody().isEmpty(), field + ": choice-item must have entries");
        }
    }

    /**
     * Calls POST /erupt-api/comp/auto-complete/{erupt}/{field} for AutoCompleteModel
     * and verifies a 200 list when trigger length is met.
     */
    @Test
    void testAutoComplete() {
        String erupt = AutoCompleteModel.class.getSimpleName();
        // 'city' has triggerLength=1; send a single-char val
        ResponseEntity<List> resp = rest.exchange(
                "/erupt-api/comp/auto-complete/" + erupt + "/city?val=B",
                HttpMethod.POST,
                new HttpEntity<>(Map.of(), authHeaders),
                List.class);
        assertEquals(HttpStatus.OK, resp.getStatusCode(), "auto-complete must return 200");
        assertNotNull(resp.getBody());
    }

    /**
     * Static candidates declared via @AutoCompleteType(values) are filtered case-insensitively
     * by the input and served without any handler.
     */
    @Test
    @SuppressWarnings("unchecked")
    void testAutoCompleteStaticValues() {
        String erupt = AutoCompleteModel.class.getSimpleName();
        ResponseEntity<List> resp = rest.exchange(
                "/erupt-api/comp/auto-complete/" + erupt + "/country?val=ch",
                HttpMethod.POST,
                new HttpEntity<>(Map.of(), authHeaders),
                List.class);
        assertEquals(HttpStatus.OK, resp.getStatusCode());
        List<Object> items = resp.getBody();
        assertNotNull(items);
        assertTrue(items.contains("China") && items.contains("Chile"), "matching candidates must be returned");
        assertFalse(items.contains("Canada"), "non-matching candidates must be filtered out");
    }

    // ─── EruptTabController ───────────────────────────────────────────────────

    /**
     * Tests the tab-add endpoint for TabTableAddModel.children (TAB_TABLE_ADD).
     */
    @Test
    void testTabAdd() {
        String erupt = TabTableAddModel.class.getSimpleName();
        String body = """
                {"name":"tab-test"}
                """;
        ResponseEntity<Map> resp = post(
                "/erupt-api/data/modify/tab-add/" + erupt + "/children", body);
        // Expects 200 (may be success or validation error, not 500)
        assertNotEquals(HttpStatus.INTERNAL_SERVER_ERROR, resp.getStatusCode(),
                "tab-add must not return 500");
    }

    // ─── EruptToolController ──────────────────────────────────────────────────

    /**
     * Verifies GET /erupt-api/tool/log returns 200.
     * Log endpoint permission type is MENU; verifies the HTTP layer does not return 5xx.
     */
    @Test
    void testEruptLog() {
        ResponseEntity<String> resp = rest.exchange(
                "/erupt-api/tool/log?size=100",
                HttpMethod.GET,
                new HttpEntity<>(authHeaders),
                String.class);
        assertNotEquals(HttpStatus.INTERNAL_SERVER_ERROR, resp.getStatusCode(),
                "log endpoint must not return 500");
        assertNotNull(resp.getBody());
    }

    // ─── Helpers ──────────────────────────────────────────────────────────────

    /**
     * Finds the id of a record in the table query response list by matching the given field value.
     */
    @SuppressWarnings("unchecked")
    private Long findIdByName(String eruptName, String value, String fieldName) {
        String body = """
                {"pageIndex":1,"pageSize":100}
                """;
        ResponseEntity<Map> resp = post("/erupt-api/data/table/" + eruptName, body);
        if (!resp.getStatusCode().is2xxSuccessful() || resp.getBody() == null) return null;

        List<Map<String, Object>> list = (List<Map<String, Object>>) resp.getBody().get("list");
        if (list == null) return null;
        return list.stream()
                .filter(row -> value.equals(row.get(fieldName)))
                .map(row -> ((Number) row.get("id")).longValue())
                .findFirst()
                .orElse(null);
    }
}
