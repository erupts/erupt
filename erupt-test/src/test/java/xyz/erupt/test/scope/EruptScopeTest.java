package xyz.erupt.test.scope;

import com.google.gson.JsonObject;
import jakarta.annotation.Resource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import xyz.erupt.annotation.config.QueryExpression;
import xyz.erupt.annotation.query.Condition;
import xyz.erupt.core.context.MetaContext;
import xyz.erupt.core.context.MetaErupt;
import xyz.erupt.core.context.MetaUser;
import xyz.erupt.core.controller.EruptBuildController;
import xyz.erupt.core.controller.EruptDataController;
import xyz.erupt.core.exception.EruptWebApiRuntimeException;
import xyz.erupt.core.query.EruptQuery;
import xyz.erupt.core.scope.EruptScopeService;
import xyz.erupt.core.scope.EruptScopes;
import xyz.erupt.core.service.EruptCoreService;
import xyz.erupt.core.service.EruptModifyService;
import xyz.erupt.core.service.EruptService;
import xyz.erupt.core.service.PreEruptDataService;
import xyz.erupt.core.view.EruptModel;
import xyz.erupt.core.view.Page;
import xyz.erupt.core.view.TableQuery;
import xyz.erupt.core.view.TreeModel;
import xyz.erupt.test.EruptApplicationTests;
import xyz.erupt.test.model.edit.RefTargetModel;
import xyz.erupt.test.scope.model.ProjectScope;
import xyz.erupt.test.scope.model.ScopedTask;
import xyz.erupt.test.scope.model.TargetScopedTask;
import xyz.erupt.upms.controller.EruptScopeController;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * A JPA model bound to a scope: the signed pick filters lists, guards ids and fills writes.
 */
@Transactional
class EruptScopeTest extends EruptApplicationTests {

    @Resource
    private EruptScopeService scopeService;

    @Resource
    private EruptService eruptService;

    @Resource
    private EruptModifyService eruptModifyService;

    @Resource
    private PreEruptDataService preEruptDataService;

    @Resource
    private EruptBuildController buildController;

    @Resource
    private EruptDataController dataController;

    @Resource
    private EruptScopeController scopeController;

    private static EruptModel tasks() {
        return EruptCoreService.getErupt(ScopedTask.class.getSimpleName());
    }

    @BeforeEach
    void seed() {
        this.request(null, 1L);
        eruptDao.lambdaQuery(ScopedTask.class).delete();
        for (String[] row : new String[][]{{"a1", "alpha", null}, {"a2", "alpha", null}, {"b1", "beta", "urgent"}, {"b2", "beta", null}}) {
            ScopedTask task = new ScopedTask();
            task.setName(row[0]);
            task.setProject(row[1]);
            task.setTag(row[2]);
            eruptDao.persist(task);
        }
    }

    @AfterEach
    void clear() {
        MetaContext.remove();
        RequestContextHolder.resetRequestAttributes();
    }

    // A fresh request: the scope header, if any, and the user behind it
    private void request(String scopeHeader, long uid) {
        MetaContext.remove();
        MetaContext.register(new MetaUser(uid, "u" + uid, "u" + uid));
        // the request is for the scoped model, as the security interceptor records it
        MetaContext.register(new MetaErupt(ScopedTask.class.getSimpleName()));
        MockHttpServletRequest request = new MockHttpServletRequest();
        if (null != scopeHeader) request.addHeader(EruptScopeService.HEADER, scopeHeader);
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
    }

    // The erupt-scope header a page sends for this pick: plain JSON, URL-encoded
    private static String pick(String project) {
        return URLEncoder.encode("{\"ProjectScope\":{\"project\":\"" + project + "\"}}", StandardCharsets.UTF_8);
    }

    private List<String> names(Condition... search) {
        TableQuery query = new TableQuery();
        query.setCondition(new ArrayList<>(List.of(search)));
        query.setPageIndex(1);
        query.setPageSize(50);
        Page page = eruptService.getEruptData(tasks(), query, null);
        return page.getList().stream().map(it -> String.valueOf(it.get("name"))).sorted().toList();
    }

    private Long id(String name) {
        return eruptDao.lambdaQuery(ScopedTask.class).eq(ScopedTask::getName, name).one().getId();
    }

    @Test
    void noPickIsRefused() {
        assertThrows(EruptWebApiRuntimeException.class, () -> EruptScopes.get(ProjectScope.class), "a required field is never guessed");
        assertThrows(EruptWebApiRuntimeException.class, this::names, "nor is the list run unscoped");
    }

    @Test
    void signedPickFiltersTheList() {
        this.request(pick("beta"), 1L);
        assertEquals("beta", EruptScopes.get(ProjectScope.class).getProject());
        assertEquals(List.of("b1", "b2"), this.names());
    }

    // The names a tree or a checkbox of another page offers of the tasks, under the conditions that page adds
    private List<String> offered(Condition... conditions) {
        EruptQuery query = EruptQuery.builder().conditions(new ArrayList<>(List.of(conditions))).build();
        return preEruptDataService.geneTree(tasks(), "id", "name", "", tasks().getErupt().tree().rootPid(), query)
                .stream().map(TreeModel::getLabel).sorted().toList();
    }

    // the model's own tree is scoped even when the request names the scope form as its page (issue #516)
    @Test
    void theOwnTreeIgnoresThePageTheRequestClaims() {
        this.request(pick("beta"), 1L);
        assertEquals(List.of("b1", "b2"), dataController.getEruptTreeData(tasks().getEruptName()).stream().map(TreeModel::getLabel).sorted().toList());
        MetaContext.register(new MetaErupt(ProjectScope.class.getSimpleName()));
        assertThrows(EruptWebApiRuntimeException.class, () -> dataController.getEruptTreeData(tasks().getEruptName()));
    }

    // a search or a depend on the very field the scope binds narrows the scope, it does not replace it (issue #516)
    @Test
    void aConditionOnTheScopedFieldNarrowsTheScope() {
        this.request(pick("beta"), 1L);
        Condition alpha = new Condition("project", "alpha", QueryExpression.EQ);
        assertEquals(List.of(), this.offered(alpha));
        assertEquals(List.of(), this.names(alpha));
        assertEquals(List.of("b1"), this.offered(new Condition("name", List.of("a1", "b1"), QueryExpression.IN), new Condition("name", "b1", QueryExpression.EQ)),
                "two conditions on one field keep a value each");
    }

    // a page in another scope, or in none, has nowhere to pick this one: its pickers offer every row, as before #516
    @Test
    void aPageOutsideTheScopeIsOfferedEveryRow() {
        this.request(pick("beta"), 1L);
        MetaContext.register(new MetaErupt(TargetScopedTask.class.getSimpleName()));
        assertEquals(List.of("a1", "a2", "b1", "b2"), this.offered());
        MetaContext.register(new MetaErupt(RefTargetModel.class.getSimpleName()));
        assertEquals(List.of("a1", "a2", "b1", "b2"), this.offered());
    }

    @Test
    void optionsAreCheckedOnPick() {
        assertThrows(EruptWebApiRuntimeException.class, () -> scopeService.accept(ProjectScope.class, this.form("gamma")));
        assertEquals("Beta", scopeService.accept(ProjectScope.class, this.form("beta")).labels().get("project"));
    }

    @Test
    void headerValuesOutsideTheOptionsAreIgnored() {
        this.request(pick("gamma"), 1L);
        assertThrows(EruptWebApiRuntimeException.class, this::names, "a value the user may not pick counts as no pick");

        this.request("not json", 1L);
        assertThrows(EruptWebApiRuntimeException.class, this::names, "so does a malformed header");
    }

    @Test
    void freeTextFieldsAreTakenAsTyped() {
        String header = URLEncoder.encode("{\"ProjectScope\":{\"project\":\"beta\",\"tag\":\"urgent\"}}", StandardCharsets.UTF_8);
        this.request(header, 1L);
        assertEquals("urgent", EruptScopes.get(ProjectScope.class).getTag());
        assertEquals(List.of("b1"), this.names(), "a free-text field binds like a choice");
    }

    @Test
    void onlyTheScopeOfTheRequestedModelIsRead() {
        this.request(pick("beta"), 1L);
        MetaContext.register(new MetaErupt(RefTargetModel.class.getSimpleName()));
        assertThrows(EruptWebApiRuntimeException.class, () -> EruptScopes.get(ProjectScope.class), "a model without the scope ignores it in the header");
    }

    // An AI tool runs on a worker thread that holds no request: the pick travels in MetaContext
    @Test
    void thePickReachesWorkOffTheRequestThread() {
        this.request(null, 1L);
        RequestContextHolder.resetRequestAttributes();
        assertThrows(EruptWebApiRuntimeException.class, this::names, "no request and no carried pick: still refused");

        this.request(null, 1L);
        RequestContextHolder.resetRequestAttributes();
        MetaContext.registerScope(pick("beta"));
        assertEquals(List.of("b1", "b2"), this.names());
    }

    // One AI turn calls tool after tool in one context: what the first model resolved must not
    // stand in for the next
    @Test
    void eachModelOfOneContextReadsItsOwnScope() {
        this.request(pick("beta"), 1L);
        MetaContext.register(new MetaErupt(RefTargetModel.class.getSimpleName()));
        assertThrows(EruptWebApiRuntimeException.class, () -> EruptScopes.get(ProjectScope.class));
        MetaContext.register(new MetaErupt(ScopedTask.class.getSimpleName()));
        assertEquals(List.of("b1", "b2"), this.names());
    }

    @Test
    void idsOutsideTheScopeAreRefused() {
        this.request(pick("beta"), 1L);
        eruptService.verifyIdPermissions(tasks(), String.valueOf(this.id("b1")));
        assertThrows(EruptWebApiRuntimeException.class, () -> eruptService.verifyIdPermissions(tasks(), String.valueOf(this.id("a1"))));
    }

    @Test
    void aBatchOfIdsIsCheckedAtOnce() {
        this.request(pick("beta"), 1L);
        eruptService.verifyIdPermissions(tasks(), List.of(String.valueOf(this.id("b1")), String.valueOf(this.id("b2")), String.valueOf(this.id("b1"))));
        assertThrows(EruptWebApiRuntimeException.class, () -> eruptService.verifyIdPermissions(tasks(),
                List.of(String.valueOf(this.id("b1")), String.valueOf(this.id("a1")))), "one id outside the scope fails the whole batch");
    }

    @Test
    void writesAreForcedIntoTheScope() {
        this.request(pick("beta"), 1L);
        JsonObject add = new JsonObject();
        add.addProperty("name", "b3");
        add.addProperty("project", "alpha");
        eruptModifyService.insertEruptData(tasks(), add);
        assertEquals("beta", eruptDao.lambdaQuery(ScopedTask.class).eq(ScopedTask::getName, "b3").one().getProject());

        JsonObject edit = new JsonObject();
        edit.addProperty("id", this.id("b1"));
        edit.addProperty("name", "b1-renamed");
        edit.addProperty("project", "alpha");
        eruptModifyService.updateEruptData(tasks(), edit);
        assertEquals("beta", eruptDao.lambdaQuery(ScopedTask.class).eq(ScopedTask::getName, "b1-renamed").one().getProject());
    }

    @Test
    void buildAnnouncesTheBinding() throws Exception {
        var scope = buildController.getEruptBuild(ScopedTask.class.getSimpleName()).getScope();
        assertEquals(ProjectScope.class.getSimpleName(), scope.getName());
        assertEquals(List.of("project", "tag"), scope.getBind());
        assertTrue(EruptCoreService.isEruptNested(tasks(), ProjectScope.class.getSimpleName()), "the scope form loads under the model's menu");
    }

    @Test
    void headerListsVisibleScopesWithoutGuessedDefaults() {
        EruptScopeController.ScopeView view = scopeController.scopes().stream()
                .filter(it -> it.getName().equals(ProjectScope.class.getSimpleName())).findFirst().orElseThrow();
        assertEquals(ScopedTask.class.getSimpleName(), view.getParent());
        assertEquals(List.of(ScopedTask.class.getSimpleName()), view.getModels(), "shown on the pages of these models only");
        assertEquals(List.of("project", "tag"), view.getFields());
        assertNull(view.getDefaults(), "no addBehavior value for the required project: the page asks");
    }

    private JsonObject form(String project) {
        JsonObject form = new JsonObject();
        form.addProperty("project", project);
        return form;
    }

}
