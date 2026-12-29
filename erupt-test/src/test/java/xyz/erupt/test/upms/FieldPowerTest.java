package xyz.erupt.test.upms;

import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import jakarta.annotation.Resource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import xyz.erupt.annotation.EruptField;
import xyz.erupt.annotation.config.QueryExpression;
import xyz.erupt.annotation.fun.FieldPowerHandler.Access;
import xyz.erupt.annotation.fun.FieldPowerHandler.Scene;
import xyz.erupt.annotation.query.Condition;
import xyz.erupt.annotation.query.Direction;
import xyz.erupt.annotation.query.Sort;
import xyz.erupt.annotation.sub_field.Edit;
import xyz.erupt.core.context.MetaContext;
import xyz.erupt.core.context.MetaUser;
import xyz.erupt.core.exception.EruptApiErrorTip;
import xyz.erupt.core.exception.EruptWebApiRuntimeException;
import xyz.erupt.core.invoke.FieldPowerInvoke;
import xyz.erupt.core.service.EruptCoreService;
import xyz.erupt.core.service.EruptModifyService;
import xyz.erupt.core.service.EruptService;
import xyz.erupt.core.service.PreEruptDataService;
import xyz.erupt.annotation.constant.SceneEnum;
import xyz.erupt.core.util.EruptUtil;
import xyz.erupt.core.view.EruptFieldModel;
import xyz.erupt.core.view.EruptModel;
import xyz.erupt.core.view.Page;
import xyz.erupt.core.view.TableQuery;
import xyz.erupt.jpa.dao.EruptJpaUtils;
import xyz.erupt.linq.lambda.LambdaSee;
import xyz.erupt.test.EruptApplicationTests;
import xyz.erupt.test.model.erupt.FieldPowerModel;
import xyz.erupt.test.util.model.PasswordViews;
import xyz.erupt.upms.constant.EruptReqHeaderConst;
import xyz.erupt.upms.handler.UpmsFieldPowerHandler;
import xyz.erupt.upms.model.EruptMenu;
import xyz.erupt.upms.model.EruptRole;
import xyz.erupt.upms.model.EruptUser;

import java.util.*;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Field permissions: a role's rule hides a field from its users, masks it or locks it, in the
 * scenes it names, on every path that reads or writes it, and the rules of several roles meet at
 * the most lenient, scene by scene.
 */
class FieldPowerTest extends EruptApplicationTests {

    private static final String ERUPT = FieldPowerModel.class.getSimpleName();

    private static final String COST = LambdaSee.field(FieldPowerModel::getCost);

    private static final String NAME = LambdaSee.field(FieldPowerModel::getName);

    @Resource
    private UpmsFieldPowerHandler fieldPowerHandler;

    @Resource
    private EruptService eruptService;

    @Resource
    private PreEruptDataService preEruptDataService;

    @Resource
    private EruptModifyService eruptModifyService;

    @Resource
    private TransactionTemplate transactionTemplate;

    private final String token = "field-power-" + UUID.randomUUID();

    private final List<Long> rows = new ArrayList<>();

    @BeforeEach
    void setUp() {
        rows.add(this.row("cheap", 10));
        rows.add(this.row("dear", 90));
    }

    @AfterEach
    void cleanUp() {
        MetaContext.remove();
        RequestContextHolder.resetRequestAttributes();
        transactionTemplate.executeWithoutResult(tx -> rows.forEach(id -> eruptDao.delete(eruptDao.find(FieldPowerModel.class, id))));
    }

    // ---------- the rules of a user's roles ----------

    @Test
    void theMostLenientRoleThatOpensTheModelWins() {
        EruptRole hides = role(true, rule(COST, Access.HIDDEN), rule(NAME, Access.READONLY));
        EruptRole locks = role(true, rule(COST, Access.READONLY));
        assertEquals(Map.of(ERUPT, Map.of(COST, all(Access.READONLY))), rules(user(false, hides, locks)),
                "cost: hidden by one, locked by the other, so locked; name: the second role leaves it open");
        EruptRole open = role(true);
        assertEquals(Map.of(), rules(user(false, hides, open)), "a role without a rule leaves every field open");
    }

    @Test
    void aRoleThatNeverOpensTheModelHasNoSay() {
        EruptRole hides = role(true, rule(COST, Access.HIDDEN));
        EruptRole elsewhere = role(false);
        assertEquals(Map.of(ERUPT, Map.of(COST, all(Access.HIDDEN))), rules(user(false, hides, elsewhere)));
        // a model no role opens (a sub-table's) is ruled by every role
        EruptRole closed = role(false, rule(COST, Access.HIDDEN));
        assertEquals(Map.of(ERUPT, Map.of(COST, all(Access.HIDDEN))), rules(user(false, closed)));
    }

    @Test
    void anAdministratorAndADisabledRoleAreNeverRestricted() {
        EruptRole hides = role(true, rule(COST, Access.HIDDEN));
        assertTrue(rules(user(true, hides)).isEmpty());
        hides.setStatus(false);
        assertTrue(rules(user(false, hides)).isEmpty());
    }

    // ---------- a hidden field ----------

    @Test
    void aHiddenFieldIsGoneFromTheModel() {
        this.as(Access.HIDDEN);
        EruptFieldModel cost = this.model().getEruptFieldMap().get(COST);
        assertEquals(0, cost.getEruptField().views().length);
        assertEquals("", cost.getEruptField().edit().title());
        EruptModel view = EruptCoreService.getEruptView(ERUPT);
        assertEquals(0, view.getEruptFieldMap().get(COST).getEruptFieldJson().getAsJsonArray(LambdaSee.method(EruptField::views)).size());
        this.as(null);
        assertEquals(1, this.model().getEruptFieldMap().get(COST).getEruptField().views().length, "another user still sees it");
    }

    @Test
    void aSortTheListDoesNotOfferIsDropped() {
        this.as(null);
        TableQuery query = this.query();
        query.setSort(List.of(new Sort(COST, Direction.DESC)));
        assertEquals(List.of("dear", "cheap"), this.names(eruptService.getEruptData(this.model(), query, null)), "a sortable column sorts");
        query.setSort(List.of(new Sort("nope", Direction.DESC)));
        assertEquals(2, this.names(eruptService.getEruptData(this.model(), query, null)).size(), "a name that is no field never reaches the query");
        assertFalse(EruptUtil.sortable(this.model(), COST + ".nope"), "nor a path into a column the view does not show");
        String owner = LambdaSee.field(PasswordViews::getOwner), name = LambdaSee.field(EruptUser::getName);
        assertTrue(EruptJpaUtils.geneEruptHqlOrderBy(EruptCoreService.getErupt(PasswordViews.class.getSimpleName()), List.of(new Sort(owner + "_" + name, Direction.ASC)))
                .endsWith(owner + "." + name + " ASC"), "the table names a reference's column by its alias, the query by its path");
    }

    @Test
    void aHiddenFieldIsNeitherListedNorSearchedNorSorted() {
        this.as(Access.HIDDEN);
        TableQuery query = this.query();
        query.setSort(List.of(new Sort(COST, Direction.DESC)));
        Page page = eruptService.getEruptData(this.model(), query, null);
        page.getList().forEach(row -> assertFalse(row.containsKey(COST), row.toString()));
        assertEquals(List.of("cheap", "dear"), this.names(page), "the sort by the hidden cost is dropped");
        TableQuery search = this.query();
        search.setCondition(List.of(new Condition(COST, 90, QueryExpression.EQ)));
        assertEquals(2, this.names(eruptService.getEruptData(this.model(), search, null)).size(), "the condition on cost is dropped");
        assertFalse(preEruptDataService.getEruptData(this.model(), rows.get(0).toString(), false).containsKey(COST), "nor in the detail");
    }

    @Test
    void aHiddenFieldKeepsItsValueOnASaveAndRefusesACell() {
        this.as(Access.HIDDEN);
        JsonObject edit = new JsonObject();
        edit.addProperty("id", rows.get(0));
        edit.addProperty(NAME, "renamed");
        edit.addProperty(COST, 1);
        transactionTemplate.executeWithoutResult(tx -> eruptModifyService.updateEruptData(this.model(), edit));
        FieldPowerModel saved = eruptDao.find(FieldPowerModel.class, rows.get(0));
        assertEquals("renamed", saved.getName());
        assertEquals(10, saved.getCost(), "the hidden cost keeps its stored value");
        assertThrows(EruptApiErrorTip.class, () -> eruptModifyService.updateEruptCell(this.model(), rows.get(0).toString(), COST, new JsonPrimitive(1)));
    }

    // ---------- a read-only field ----------

    @Test
    void aReadOnlyFieldIsShownButNotWritten() {
        this.as(Access.READONLY);
        Edit edit = this.model().getEruptFieldMap().get(COST).getEruptField().edit();
        assertEquals("Cost", edit.title());
        assertTrue(edit.readonly().add());
        assertTrue(edit.readonly().edit());
        assertFalse(edit.readonly().allowChange());
        Page page = eruptService.getEruptData(this.model(), this.query(), null);
        page.getList().forEach(row -> assertTrue(row.containsKey(COST)));
        JsonObject data = new JsonObject();
        data.addProperty("id", rows.get(1));
        data.addProperty(NAME, "dearer");
        data.addProperty(COST, 1);
        transactionTemplate.executeWithoutResult(tx -> eruptModifyService.updateEruptData(this.model(), data));
        assertEquals(90, eruptDao.find(FieldPowerModel.class, rows.get(1)).getCost());
        assertThrows(EruptApiErrorTip.class, () -> eruptModifyService.updateEruptCell(this.model(), rows.get(1).toString(), COST, new JsonPrimitive(1)));
        // the same annotation read without the rule is untouched
        this.as(null);
        assertFalse(this.model().getEruptFieldMap().get(COST).getEruptField().edit().readonly().edit());
    }

    // ---------- a masked field ----------

    @Test
    void aMaskIsKeptToTheEndsOfAText() {
        assertEquals("138****1234", FieldPowerInvoke.mask("13812341234"));
        assertEquals("zh***san@erupt.xyz", FieldPowerInvoke.mask("zhangsan@erupt.xyz"));
        assertEquals("**", FieldPowerInvoke.mask("ab"));
        assertEquals(FieldPowerInvoke.MARK, FieldPowerInvoke.mask(90));
        assertNull(FieldPowerInvoke.mask(null));
    }

    @Test
    void aMaskedFieldIsMaskedEverywhereAndNeverSearchedSortedOrWritten() {
        this.as(NAME, Access.MASKED);
        EruptField name = this.model().getEruptFieldMap().get(NAME).getEruptField();
        assertFalse(name.edit().search().value());
        assertFalse(name.views()[0].sortable());
        assertTrue(name.edit().readonly().add());
        assertTrue(name.edit().readonly().edit());
        TableQuery query = this.query();
        query.setCondition(List.of(new Condition(NAME, "dear", QueryExpression.EQ)));
        assertEquals(List.of("c**ap", "d**r"), this.names(eruptService.getEruptData(this.model(), query, null)), "masked, and the condition is dropped");
        assertEquals("d**r", preEruptDataService.getEruptData(this.model(), rows.get(1).toString(), false).get(NAME));
        JsonObject data = new JsonObject();
        data.addProperty("id", rows.get(1));
        data.addProperty(NAME, "d**r");
        data.addProperty(COST, 91);
        transactionTemplate.executeWithoutResult(tx -> eruptModifyService.updateEruptData(this.model(), data));
        FieldPowerModel saved = eruptDao.find(FieldPowerModel.class, rows.get(1));
        assertEquals("dear", saved.getName(), "the mask sent back never overwrites the value");
        assertEquals(91, saved.getCost());
        // a value that is no text has no ends to keep
        this.as(COST, Access.MASKED);
        eruptService.getEruptData(this.model(), this.query(), null).getList().forEach(row -> assertEquals(FieldPowerInvoke.MARK, row.get(COST)));
        assertFalse(preEruptDataService.getEruptData(this.model(), rows.get(0).toString(), false).containsKey(COST));
    }

    @Test
    void aFieldMaskedInListsIsShownInFullOnItsRecord() {
        this.as(NAME, Access.MASKED, Scene.LIST, Scene.EXPORT);
        assertEquals(List.of("c**ap", "d**r"), this.names(eruptService.getEruptData(this.model(), this.query(), null)));
        assertEquals(List.of("c**ap", "d**r"), this.names(FieldPowerInvoke.export(() -> eruptService.getEruptData(this.model(), this.query(), null))));
        assertEquals("dear", preEruptDataService.getEruptData(this.model(), rows.get(1).toString(), false).get(NAME));
        Edit edit = this.model().getEruptFieldMap().get(NAME).getEruptField().edit();
        assertFalse(edit.search().value(), "a value the rows do not show is not searched");
        assertFalse(edit.readonly().edit(), "seen in full on the record, so open to its edit");
    }

    // ---------- a field kept out of one scene ----------

    @Test
    void aFieldHiddenFromExportsStaysOnScreen() {
        this.as(COST, Access.HIDDEN, Scene.EXPORT);
        eruptService.getEruptData(this.model(), this.query(), null).getList().forEach(row -> assertTrue(row.containsKey(COST)));
        assertEquals(1, this.model().getEruptFieldMap().get(COST).getEruptField().views().length);
        FieldPowerInvoke.export(() -> {
            assertEquals(0, this.model().getEruptFieldMap().get(COST).getEruptField().views().length, "no column in the file");
            eruptService.getEruptData(this.model(), this.query(), null).getList().forEach(row -> assertFalse(row.containsKey(COST)));
            return null;
        });
        assertFalse(this.model().getEruptFieldMap().get(COST).getEruptField().edit().readonly().edit(), "and still written");
    }

    @Test
    void aFieldHiddenFromTheRecordIsGoneFromItsFormsToo() {
        this.as(COST, Access.HIDDEN, Scene.DETAIL);
        assertEquals("", this.model().getEruptFieldMap().get(COST).getEruptField().edit().title());
        assertFalse(preEruptDataService.getEruptData(this.model(), rows.get(0).toString(), false).containsKey(COST));
        eruptService.getEruptData(this.model(), this.query(), null).getList().forEach(row -> assertTrue(row.containsKey(COST), "the list still shows it"));
        assertThrows(EruptWebApiRuntimeException.class, () -> FieldPowerInvoke.requireWritable(ERUPT, COST));
    }

    @Test
    void aFieldHiddenFromAFormIsLeftOutOfItAndClosedThere() {
        this.as(COST, Access.HIDDEN, Scene.ADD);
        EruptFieldModel cost = this.model().getEruptFieldMap().get(COST);
        cost.serializable();
        JsonObject hideIn = cost.getEruptFieldJson().getAsJsonObject("edit").getAsJsonObject("hideIn");
        assertTrue(hideIn.get("add").getAsBoolean());
        assertFalse(hideIn.get("edit").getAsBoolean());
        assertTrue(cost.getEruptField().edit().readonly().add());
        assertFalse(cost.getEruptField().edit().readonly().edit(), "the edit form keeps it");
        assertTrue(preEruptDataService.getEruptData(this.model(), rows.get(0).toString(), false).containsKey(COST), "and so does the record");
    }

    @Test
    void aFieldMaskedOnEditIsReadInFullAndOpenedMaskedAndClosedByItsEditForm() {
        this.as(NAME, Access.MASKED, Scene.EDIT);
        String name = eruptDao.find(FieldPowerModel.class, rows.get(0)).getName();
        assertEquals(name, preEruptDataService.getEruptData(this.model(), rows.get(0).toString(), false).get(NAME));
        assertEquals(FieldPowerInvoke.mask(name), FieldPowerInvoke.edit(() -> preEruptDataService.getEruptData(this.model(), rows.get(0).toString(), false)).get(NAME));
        assertTrue(this.model().getEruptFieldMap().get(NAME).getEruptField().edit().readonly().edit());
        JsonObject data = new JsonObject();
        data.addProperty("id", rows.get(0));
        data.addProperty(NAME, String.valueOf(FieldPowerInvoke.mask(name)));
        data.addProperty(COST, 10);
        transactionTemplate.executeWithoutResult(tx -> eruptModifyService.updateEruptData(this.model(), data));
        assertEquals(name, eruptDao.find(FieldPowerModel.class, rows.get(0)).getName(), "the mask sent back is not stored");
    }

    // ---------- a field open to one of add and edit ----------

    @Test
    void aFieldReadOnlyOnEditIsSetOnAddAndKeptAfterwards() {
        this.as(COST, Access.READONLY, Scene.EDIT);
        Edit edit = this.model().getEruptFieldMap().get(COST).getEruptField().edit();
        assertFalse(edit.readonly().add());
        assertTrue(edit.readonly().edit());
        JsonObject data = new JsonObject();
        data.addProperty("id", rows.get(0));
        data.addProperty(NAME, "cheaper");
        data.addProperty(COST, 1);
        transactionTemplate.executeWithoutResult(tx -> eruptModifyService.updateEruptData(this.model(), data));
        assertEquals(10, eruptDao.find(FieldPowerModel.class, rows.get(0)).getCost());
        assertThrows(EruptApiErrorTip.class, () -> eruptModifyService.updateEruptCell(this.model(), rows.get(0).toString(), COST, new JsonPrimitive(1)));
        assertThrows(EruptWebApiRuntimeException.class, () -> FieldPowerInvoke.requireWritable(ERUPT, COST));
    }

    @Test
    void aFieldReadOnlyOnAddIsLeftOutThenAndSetOnEdit() {
        this.as(COST, Access.READONLY, Scene.ADD);
        Edit edit = this.model().getEruptFieldMap().get(COST).getEruptField().edit();
        assertTrue(edit.readonly().add());
        assertFalse(edit.readonly().edit());
        JsonObject data = new JsonObject();
        data.addProperty("id", rows.get(0));
        data.addProperty(NAME, "cheap");
        data.addProperty(COST, 11);
        transactionTemplate.executeWithoutResult(tx -> eruptModifyService.updateEruptData(this.model(), data));
        assertEquals(11, eruptDao.find(FieldPowerModel.class, rows.get(0)).getCost());
        FieldPowerInvoke.requireWritable(ERUPT, COST);
    }

    @Test
    void rolesMeetAtTheMostLenientSceneByScene() {
        EruptRole adds = role(true, rule(COST, Access.READONLY, Scene.EDIT), rule(NAME, Access.MASKED));
        EruptRole edits = role(true, rule(COST, Access.READONLY, Scene.ADD), rule(NAME, Access.MASKED, Scene.LIST, Scene.EXPORT));
        assertEquals(Map.of(ERUPT, Map.of(NAME, Map.of(Scene.LIST, Access.MASKED, Scene.EXPORT, Access.MASKED))),
                rules(user(false, adds, edits)), "cost: each role leaves open the scene the other closes");
    }

    // ---------- a required field ----------

    @Test
    void aRequiredFieldMayNotBeLeftEmptyWhereItWrites() {
        assertEquals(Set.of(Scene.ADD, Scene.EDIT), rule(COST, Access.REQUIRED).restricts().keySet(), "a rule of no scene requires the field wherever it is written");
        assertFalse(Access.REQUIRED.fits(Scene.LIST));
        assertEquals(Map.of(), rules(user(false, role(true, rule(COST, Access.REQUIRED)), role(true))),
                "a role that does not require the field leaves it optional");
        this.as(COST, Access.REQUIRED, Scene.ADD);
        JsonObject data = new JsonObject();
        data.addProperty(NAME, "nameless cost");
        assertFalse(EruptUtil.validateEruptValue(this.model(), data, Scene.ADD).isSuccess());
        assertTrue(EruptUtil.validateEruptValue(this.model(), data, Scene.EDIT).isSuccess(), "required when added only");
        assertTrue(EruptUtil.validateEruptValue(this.model(), data).isSuccess());
        data.addProperty(COST, 5);
        assertTrue(EruptUtil.validateEruptValue(this.model(), data, Scene.ADD).isSuccess());
        assertFalse(FieldPowerInvoke.locks(ERUPT, COST, true), "required, not closed");
        JsonObject edit = EruptCoreService.getEruptView(ERUPT).getEruptFieldMap().get(COST).getEruptFieldJson().getAsJsonObject("edit");
        assertTrue(edit.getAsJsonObject("requireIn").get("add").getAsBoolean());
        assertFalse(edit.getAsJsonObject("requireIn").get("edit").getAsBoolean());
        this.as(null);
    }

    // ---------- helpers ----------

    // signs in a user whose roles leave cost at the given access (null: unrestricted)
    private void as(Access cost) {
        this.as(COST, cost);
    }

    // in the given scenes, or in all of them when none is given
    private void as(String field, Access cost, Scene... scenes) {
        MetaContext.remove();
        RequestContextHolder.resetRequestAttributes();
        String session = token + (null == cost ? "-open" : "-" + field + cost + Arrays.toString(scenes));
        fieldPowerHandler.storeRules(null == cost ? Map.of() : Map.of(ERUPT, Map.of(field, rule(field, cost, scenes).restricts())), session, 10);
        MetaContext.register(new MetaUser(1L, "field-power", "field-power"));
        MetaContext.registerToken(session);
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader(EruptReqHeaderConst.ERUPT_HEADER_TOKEN, session);
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
    }

    private EruptModel model() {
        return EruptCoreService.getErupt(ERUPT);
    }

    private TableQuery query() {
        TableQuery query = new TableQuery();
        query.setPageIndex(1);
        query.setPageSize(50);
        query.setCondition(new ArrayList<>());
        query.setSort(new ArrayList<>(List.of(new Sort("id", Direction.ASC))));
        return query;
    }

    private List<String> names(Page page) {
        return page.getList().stream().filter(it -> rows.contains(((Number) it.get("id")).longValue()))
                .map(it -> String.valueOf(it.get(NAME))).toList();
    }

    private Long row(String name, int cost) {
        return transactionTemplate.execute(tx -> {
            FieldPowerModel model = new FieldPowerModel();
            model.setName(name);
            model.setCost(cost);
            eruptDao.persist(model);
            return model.getId();
        });
    }

    // what a role restricts, by role: the stand-in of a RolePower
    private static final Map<EruptRole, Map<String, Map<String, Map<Scene, Access>>>> RULES = new IdentityHashMap<>();

    private record Rule(String field, Map<Scene, Access> restricts) {
    }

    // in the scenes named; in none: every scene, or for an access that only writes know, the two that write
    private static Rule rule(String field, Access access, Scene... scenes) {
        Map<Scene, Access> restricts = new EnumMap<>(Scene.class);
        for (Scene scene : Scene.values()) {
            if (0 == scenes.length ? (Access.REQUIRED != access || scene.write()) : List.of(scenes).contains(scene)) restricts.put(scene, access);
        }
        return new Rule(field, restricts);
    }

    private static Map<String, Map<String, Map<Scene, Access>>> rules(EruptUser user) {
        return UpmsFieldPowerHandler.rules(user, RULES::get);
    }

    private static Map<Scene, Access> all(Access access) {
        return rule(COST, access).restricts();
    }

    private static EruptRole role(boolean opensModel, Rule... rules) {
        EruptRole role = new EruptRole();
        role.setStatus(true);
        EruptMenu menu = new EruptMenu();
        menu.setValue(opensModel ? ERUPT + "?from=test" : "SomethingElse");
        role.setMenus(Set.of(menu));
        if (rules.length > 0) RULES.put(role, Map.of(ERUPT, Arrays.stream(rules).collect(Collectors.toMap(Rule::field, Rule::restricts))));
        return role;
    }

    private static EruptUser user(boolean admin, EruptRole... roles) {
        EruptUser user = new EruptUser();
        user.setIsAdmin(admin);
        user.setRoles(new HashSet<>(Arrays.asList(roles)));
        return user;
    }

}
