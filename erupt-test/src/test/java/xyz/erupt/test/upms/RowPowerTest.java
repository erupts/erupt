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
import xyz.erupt.annotation.query.Direction;
import xyz.erupt.annotation.query.Sort;
import xyz.erupt.core.config.GsonFactory;
import xyz.erupt.core.context.MetaContext;
import xyz.erupt.core.context.MetaUser;
import xyz.erupt.core.exception.EruptApiErrorTip;
import xyz.erupt.core.exception.EruptWebApiRuntimeException;
import xyz.erupt.jpa.model.BaseModel;
import xyz.erupt.core.module.MetaUserinfo;
import xyz.erupt.core.query.Column;
import xyz.erupt.core.query.EruptQuery;
import xyz.erupt.core.service.EruptCoreService;
import xyz.erupt.core.service.EruptModifyService;
import xyz.erupt.core.service.EruptService;
import xyz.erupt.core.service.PreEruptDataService;
import xyz.erupt.core.view.EruptModel;
import xyz.erupt.core.view.TableQuery;
import xyz.erupt.linq.lambda.LambdaSee;
import xyz.erupt.test.EruptApplicationTests;
import xyz.erupt.test.upms.model.RowPowerModel;
import xyz.erupt.test.upms.model.RowPowerSelfModel;
import xyz.erupt.upms.constant.EruptReqHeaderConst;
import xyz.erupt.upms.constant.SessionKey;
import xyz.erupt.upms.handler.UpmsRowPowerHandler;
import xyz.erupt.upms.model.*;
import xyz.erupt.upms.spi.RolePower;
import xyz.erupt.upms.spi.RolePower.Scope;
import xyz.erupt.upms.service.EruptSessionService;

import java.util.*;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Row permissions: a role's rule says which rows of a model its users reach, by the row's owner
 * field, on the list, on a reference and when a row is asked for by its id; the rules of several
 * roles add up, and a model without a rule keeps the reach its class gives it.
 */
class RowPowerTest extends EruptApplicationTests {

    private static final String ERUPT = RowPowerModel.class.getSimpleName();

    private static final String SELF_ERUPT = RowPowerSelfModel.class.getSimpleName();

    private static final String NAME = LambdaSee.field(RowPowerModel::getName);

    private static final String OWNER = LambdaSee.field(RowPowerModel::getOwner);

    private static final String ORG = LambdaSee.field(RowPowerModel::getOrg);

    private static final String KIND = LambdaSee.field(RowPowerModel::getKind);

    private static final String CREATOR = LambdaSee.field(RowPowerSelfModel::getCreateUser);

    @Resource
    private EruptService eruptService;

    @Resource
    private EruptModifyService eruptModifyService;

    @Resource
    private PreEruptDataService preEruptDataService;

    @Resource
    private EruptSessionService sessionService;

    @Resource
    private TransactionTemplate transactionTemplate;

    private final String mark = UUID.randomUUID().toString().substring(0, 8);

    // newest first: a row before its owner, a user before its organization, a child before its parent
    private final Deque<BaseModel> created = new ArrayDeque<>();

    private EruptOrg head, branch;

    private EruptUser boss, clerk, outsider;

    private Long bossRow, clerkRow, outsiderRow, bossNote, clerkNote;

    // rows a test adds to the three every test starts with
    private final Set<Long> moreRows = new HashSet<>();

    @BeforeEach
    void setUp() {
        head = this.org("head", null);
        branch = this.org("branch", head);
        boss = this.user("boss", head);
        clerk = this.user("clerk", branch);
        outsider = this.user("outsider", null);
        bossRow = this.row("boss", boss, head);
        clerkRow = this.row("clerk", clerk, branch);
        outsiderRow = this.row("outsider", outsider, null);
        bossNote = this.note("boss", boss);
        clerkNote = this.note("clerk", clerk);
    }

    @AfterEach
    void cleanUp() {
        MetaContext.remove();
        RequestContextHolder.resetRequestAttributes();
        StandInRolePower.ROWS.clear();
        transactionTemplate.executeWithoutResult(tx -> {
            // a user lets go of what was made after it
            for (BaseModel it : created) {
                if (!(it instanceof EruptUser)) continue;
                EruptUser user = eruptDao.find(EruptUser.class, it.getId());
                user.setRoles(new HashSet<>());
                user.setEruptPost(null);
            }
            eruptDao.flush();
            for (BaseModel it : created) eruptDao.delete(eruptDao.find(it.getClass(), it.getId()));
        });
    }

    // ---------- the reach of a user's roles ----------

    @Test
    void theRolesThatOpenTheModelAddUp() {
        EruptModel model = EruptCoreService.getErupt(ERUPT);
        String own = ERUPT + "." + OWNER + ".id = 7";
        assertEquals(own, condition(member(7L, role(true, rule(ERUPT, Scope.SELF, OWNER))), model));
        assertNull(condition(member(7L, role(true, rule(ERUPT, Scope.SELF, OWNER)), role(true)), model),
                "a role without a rule on the model reaches every row of it");
        assertEquals(own, condition(member(7L, role(true, rule(ERUPT, Scope.SELF, OWNER)), role(false)), model),
                "a role that never opens the model has no say");
        assertEquals(own, condition(member(7L, role(false, rule(ERUPT, Scope.SELF, OWNER))), model),
                "a model no role opens is ruled by every role");
        assertNull(condition(member(7L, role(true, rule(ERUPT, Scope.SELF, OWNER)), role(true, rule(ERUPT, Scope.ALL, OWNER))), model));
        EruptUser admin = member(7L, role(true, rule(ERUPT, Scope.SELF, OWNER)));
        admin.setIsAdmin(true);
        assertNull(condition(admin, model));
        EruptRole disabled = role(true, rule(ERUPT, Scope.SELF, OWNER));
        disabled.setStatus(false);
        assertNull(condition(member(7L, disabled), model));
    }

    @Test
    void aRuleThatCannotBeMetReachesNothing() {
        EruptModel model = EruptCoreService.getErupt(ERUPT);
        assertEquals(UpmsRowPowerHandler.NONE, condition(member(7L, role(true, rule(ERUPT, Scope.SELF, ORG))), model),
                "an organization is nobody's own");
        assertEquals(UpmsRowPowerHandler.NONE, condition(member(7L, role(true, rule(ERUPT, Scope.SELF, "gone"))), model),
                "the owner field left the model");
        assertEquals(UpmsRowPowerHandler.NONE, condition(member(7L, role(true, rule(ERUPT, Scope.ORG, OWNER))), model),
                "the user belongs to no organization");
    }

    // ---------- a rule on the list, on a reference, on an id ----------

    @Test
    void ownRowsOnly() {
        this.as(clerk, rule(ERUPT, Scope.SELF, OWNER));
        assertEquals(List.of("clerk"), this.listed(ERUPT));
        assertEquals(List.of("clerk"), this.referred());
        assertDoesNotThrow(() -> eruptService.verifyIdPermissions(EruptCoreService.getErupt(ERUPT), String.valueOf(clerkRow)));
        assertThrows(EruptWebApiRuntimeException.class, () -> eruptService.verifyIdPermissions(EruptCoreService.getErupt(ERUPT), String.valueOf(bossRow)));
        assertThrows(EruptWebApiRuntimeException.class, () -> eruptService.verifyIdPermissions(EruptCoreService.getErupt(ERUPT),
                List.of(String.valueOf(clerkRow), String.valueOf(bossRow))), "one row out of reach refuses the batch");
    }

    // ---------- what a rule asks besides ----------

    @Test
    void theRowsOfTheScopeThatMeetWhatTheRuleAsks() {
        EruptModel model = EruptCoreService.getErupt(ERUPT);
        String closed = ERUPT + "." + KIND + " = 'closed'";
        assertEquals(closed, condition(member(7L, role(true, asking(Scope.ALL, OWNER, closed))), model), "every row that meets it");
        assertEquals("(" + ERUPT + "." + OWNER + ".id = 7 and " + closed + ")", condition(member(7L, role(true, asking(Scope.SELF, OWNER, closed))), model));
        assertEquals(UpmsRowPowerHandler.NONE, condition(member(7L, role(true, asking(Scope.ALL, OWNER, UpmsRowPowerHandler.NONE))), model), "a condition nothing meets");
        assertEquals(UpmsRowPowerHandler.NONE, condition(member(7L, role(true, asking(Scope.SELF, ORG, closed))), model), "a scope nothing meets stays so");
        this.as(clerk, asking(Scope.ALL, OWNER, closed));
        assertEquals(List.of("boss", "outsider"), this.listed(ERUPT));
        assertThrows(EruptWebApiRuntimeException.class, () -> eruptService.verifyIdPermissions(EruptCoreService.getErupt(ERUPT), String.valueOf(clerkRow)));
        this.as(clerk, asking(Scope.SELF, OWNER, ERUPT + "." + KIND + " in ('open', 'closed')"));
        assertEquals(List.of("clerk"), this.listed(ERUPT));
        this.as(clerk, asking(Scope.SELF, OWNER, closed));
        assertEquals(List.of(), this.listed(ERUPT));
        // the way a bean writes it: the values read where a rule keeps them, compared as the field's own type
        transactionTemplate.executeWithoutResult(tx -> eruptDao.find(RowPowerModel.class, bossRow).setAsked(new HashMap<>(Map.of(0, "open", 1, String.valueOf(clerkRow), 2, "cl%"))));
        String asked = "(select %s from " + ERUPT + " w join w." + LambdaSee.field(RowPowerModel::getAsked) + " v where w.id = " + bossRow + " and key(v) %s)";
        this.as(clerk, asking(Scope.ALL, OWNER, ERUPT + "." + KIND + " = " + String.format(asked, "v", "= 0")));
        assertEquals(List.of("clerk"), this.listed(ERUPT));
        String number = String.format(asked, "cast(v as BigDecimal)", "= 1");
        this.as(clerk, asking(Scope.ALL, OWNER, "(" + ERUPT + ".id >= " + number + " and " + ERUPT + ".id <= " + number + ")"));
        assertEquals(List.of("clerk"), this.listed(ERUPT));
        this.as(clerk, asking(Scope.ALL, OWNER, ERUPT + ".id != " + number));
        assertEquals(List.of("boss", "outsider"), this.listed(ERUPT));
        this.as(clerk, asking(Scope.ALL, OWNER, ERUPT + ".id in " + String.format(asked, "cast(v as BigDecimal)", "in (1)")));
        assertEquals(List.of("clerk"), this.listed(ERUPT));
        this.as(clerk, asking(Scope.ALL, OWNER, ERUPT + "." + KIND + " like " + String.format(asked, "v", "= 2")));
        assertEquals(List.of("boss", "outsider"), this.listed(ERUPT));
    }

    // ---------- the wider scopes ----------

    @Test
    void theOrganizationsARuleNames() {
        this.as(outsider, new Rule(ERUPT, new RolePower.Row(Scope.CUSTOM_ORG, ORG, List.of(branch.getId()))));
        assertEquals(List.of("clerk"), this.listed(ERUPT), "wherever the user belongs");
        this.as(outsider, new Rule(ERUPT, new RolePower.Row(Scope.CUSTOM_ORG, OWNER, List.of(head.getId()))));
        assertEquals(List.of("boss"), this.listed(ERUPT), "by the owners' organization");
        this.as(outsider, rule(ERUPT, Scope.CUSTOM_ORG, ORG));
        assertEquals(List.of(), this.listed(ERUPT), "a rule that names none reaches nothing");
    }

    @Test
    void theOrganizationsAUserHeadsOrSupervises() {
        transactionTemplate.executeWithoutResult(tx -> eruptDao.find(EruptUser.class, clerk.getId()).setHeadOrg(new HashSet<>(Set.of(head.getId()))));
        this.as(clerk, rule(ERUPT, Scope.ORG_AND_MANAGED, ORG));
        assertEquals(List.of("boss", "clerk"), this.listed(ERUPT), "the one headed, with those under it");
        transactionTemplate.executeWithoutResult(tx -> {
            EruptUser managed = eruptDao.find(EruptUser.class, outsider.getId());
            managed.setDivisionOrg(new HashSet<>(Set.of(branch.getId())));
        });
        this.as(outsider, rule(ERUPT, Scope.ORG_AND_MANAGED, OWNER));
        assertEquals(List.of("clerk"), this.listed(ERUPT), "a user of no organization still supervises one");
        this.as(boss, rule(ERUPT, Scope.ORG_AND_MANAGED, ORG));
        assertEquals(List.of("boss", "clerk"), this.listed(ERUPT), "without any to manage: the user's own and below");
    }

    @Test
    void oneselfAndThoseBelowOnTheSameOrganization() {
        EruptPost senior = this.post("senior", 9), junior = this.post("junior", 1);
        EruptUser trainee = this.user("trainee", head);
        transactionTemplate.executeWithoutResult(tx -> {
            eruptDao.find(EruptUser.class, boss.getId()).setEruptPost(senior);
            eruptDao.find(EruptUser.class, trainee.getId()).setEruptPost(junior);
            // of a lower post, but of another organization
            eruptDao.find(EruptUser.class, clerk.getId()).setEruptPost(junior);
        });
        moreRows.add(this.row("trainee", trainee, head));
        this.as(boss, rule(ERUPT, Scope.SELF_AND_SUBORDINATE, OWNER));
        assertEquals(List.of("boss", "trainee"), this.listed(ERUPT));
        this.as(trainee, rule(ERUPT, Scope.SELF_AND_SUBORDINATE, OWNER));
        assertEquals(List.of("trainee"), this.listed(ERUPT), "nobody is below the lowest post");
        this.as(outsider, rule(ERUPT, Scope.SELF_AND_SUBORDINATE, OWNER));
        assertEquals(List.of("outsider"), this.listed(ERUPT), "nor below a user without a post");
        assertEquals(UpmsRowPowerHandler.NONE, condition(member(7L, role(true, rule(ERUPT, Scope.SELF_AND_SUBORDINATE, ORG))), EruptCoreService.getErupt(ERUPT)),
                "an organization is nobody's own");
    }

    // ---------- a rule on what is written ----------

    @Test
    void aRowIsNeitherAddedBeyondTheReachNorMovedOutOfIt() {
        this.as(clerk, rule(ERUPT, Scope.SELF, OWNER));
        EruptModel model = EruptCoreService.getErupt(ERUPT);
        Object mine = transactionTemplate.execute(tx -> eruptModifyService.insertEruptData(model, this.written(null, "mine", clerk)));
        created.push(eruptDao.find(RowPowerModel.class, mine));
        long rows = this.rows();
        assertThrows(EruptApiErrorTip.class, () -> transactionTemplate.executeWithoutResult(tx ->
                eruptModifyService.insertEruptData(model, this.written(null, "not mine", boss))), "a row for somebody else");
        assertEquals(rows, this.rows(), "the refused row is not kept");
        assertThrows(EruptApiErrorTip.class, () -> transactionTemplate.executeWithoutResult(tx ->
                eruptModifyService.updateEruptData(model, this.written(clerkRow, "clerk", boss))), "one's row handed to somebody else");
        assertEquals(clerk.getId(), eruptDao.find(RowPowerModel.class, clerkRow).getOwner().getId(), "the refused change is not kept");
        assertDoesNotThrow(() -> transactionTemplate.executeWithoutResult(tx ->
                eruptModifyService.updateEruptData(model, this.written(clerkRow, "renamed", clerk))));
        // the approver's session applies an approved edit, whose requester was checked already
        assertDoesNotThrow(() -> transactionTemplate.executeWithoutResult(tx ->
                eruptModifyService.updateEruptData(model, this.written(clerkRow, "clerk", clerk), false)));
    }

    @Test
    void aWriteIsFreeWithoutARule() {
        this.as(clerk);
        Object row = transactionTemplate.execute(tx -> eruptModifyService.insertEruptData(EruptCoreService.getErupt(ERUPT), this.written(null, "anyone's", boss)));
        created.push(eruptDao.find(RowPowerModel.class, row));
        assertNotNull(row);
    }

    @Test
    void theOrganizationByTheOwnersOrByTheRowsOwn() {
        this.as(boss, rule(ERUPT, Scope.ORG, OWNER));
        assertEquals(List.of("boss"), this.listed(ERUPT));
        this.as(boss, rule(ERUPT, Scope.ORG_AND_SUB, OWNER));
        assertEquals(List.of("boss", "clerk"), this.listed(ERUPT));
        this.as(clerk, rule(ERUPT, Scope.ORG_AND_SUB, OWNER));
        assertEquals(List.of("clerk"), this.listed(ERUPT), "nothing above the user's organization");
        this.as(boss, rule(ERUPT, Scope.ORG, ORG));
        assertEquals(List.of("boss"), this.listed(ERUPT));
        this.as(boss, rule(ERUPT, Scope.ORG_AND_SUB, ORG));
        assertEquals(List.of("boss", "clerk"), this.listed(ERUPT));
        this.as(outsider, rule(ERUPT, Scope.ORG, OWNER));
        assertEquals(List.of(), this.listed(ERUPT));
    }

    @Test
    void everyRowWithoutARuleOrWithAll() {
        this.as(clerk);
        assertEquals(List.of("boss", "clerk", "outsider"), this.listed(ERUPT));
        this.as(clerk, rule(ERUPT, Scope.ALL, OWNER));
        assertEquals(List.of("boss", "clerk", "outsider"), this.listed(ERUPT));
        assertDoesNotThrow(() -> eruptService.verifyIdPermissions(EruptCoreService.getErupt(ERUPT), String.valueOf(outsiderRow)));
    }

    // ---------- the reach a model's class gives it ----------

    @Test
    void aLookerKeepsItsReachOnTheListAndOnAnId() {
        this.as(clerk);
        assertEquals(List.of("clerk"), this.listed(SELF_ERUPT));
        assertDoesNotThrow(() -> eruptService.verifyIdPermissions(EruptCoreService.getErupt(SELF_ERUPT), String.valueOf(clerkNote)));
        assertThrows(EruptWebApiRuntimeException.class, () -> eruptService.verifyIdPermissions(EruptCoreService.getErupt(SELF_ERUPT), String.valueOf(bossNote)),
                "another user's row is as missing by its id as it is from the list");
    }

    @Test
    void aRuleTakesALookersPlace() {
        this.as(clerk, rule(SELF_ERUPT, Scope.ALL, CREATOR));
        assertEquals(List.of("boss", "clerk"), this.listed(SELF_ERUPT));
        this.as(boss, rule(SELF_ERUPT, Scope.ORG_AND_SUB, CREATOR));
        assertEquals(List.of("boss", "clerk"), this.listed(SELF_ERUPT));
        assertDoesNotThrow(() -> eruptService.verifyIdPermissions(EruptCoreService.getErupt(SELF_ERUPT), String.valueOf(clerkNote)));
    }

    // ---------- helpers ----------

    // signs the user in, holding one role of the given rules
    private void as(EruptUser user, Rule... rules) {
        MetaContext.remove();
        RequestContextHolder.resetRequestAttributes();
        transactionTemplate.executeWithoutResult(tx -> {
            EruptRole role = new EruptRole();
            role.setCode("row-power-" + UUID.randomUUID());
            role.setName(role.getCode());
            role.setStatus(true);
            eruptDao.persist(role);
            created.push(role);
            for (Rule rule : rules) StandInRolePower.ROWS.put(role.getId() + "#" + rule.erupt(), rule.row());
            EruptUser managed = eruptDao.find(EruptUser.class, user.getId());
            managed.setRoles(new HashSet<>(Set.of(role)));
        });
        String token = "row-power-" + UUID.randomUUID();
        MetaUserinfo info = new MetaUserinfo();
        info.setId(user.getId());
        info.setAccount(user.getAccount());
        info.setUsername(user.getName());
        sessionService.put(SessionKey.USER_INFO + token, GsonFactory.getGson().toJson(info), 10, TimeUnit.MINUTES);
        MetaContext.register(new MetaUser(user.getId(), user.getAccount(), user.getName()));
        MetaContext.registerToken(token);
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader(EruptReqHeaderConst.ERUPT_HEADER_TOKEN, token);
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
    }

    // the names of this test's rows the list shows
    private List<String> listed(String erupt) {
        TableQuery query = new TableQuery();
        query.setPageIndex(1);
        query.setPageSize(500);
        query.setCondition(new ArrayList<>());
        query.setSort(new ArrayList<>(List.of(new Sort(NAME, Direction.ASC))));
        Set<Long> mine = new HashSet<>(ERUPT.equals(erupt) ? Set.of(bossRow, clerkRow, outsiderRow) : Set.of(bossNote, clerkNote));
        mine.addAll(moreRows);
        return eruptService.getEruptData(EruptCoreService.getErupt(erupt), query, null).getList().stream()
                .filter(it -> mine.contains(((Number) it.get("id")).longValue())).map(it -> String.valueOf(it.get(NAME))).toList();
    }

    // a row as a form submits it
    private JsonObject written(Long id, String name, EruptUser owner) {
        JsonObject row = new JsonObject(), ownedBy = new JsonObject();
        if (null != id) row.add("id", new JsonPrimitive(id));
        row.addProperty(NAME, name);
        ownedBy.addProperty("id", owner.getId());
        row.add(OWNER, ownedBy);
        return row;
    }

    private long rows() {
        return eruptDao.getEntityManager().createQuery("select count(*) from " + ERUPT, Long.class).getSingleResult();
    }

    // the names a reference to the model offers
    private List<String> referred() {
        Set<Object> mine = Set.of(bossRow, clerkRow, outsiderRow);
        return preEruptDataService.createColumnQuery(EruptCoreService.getErupt(ERUPT),
                        List.of(new Column("id", "id"), new Column(NAME, NAME)), EruptQuery.builder().build()).stream()
                .filter(it -> mine.contains(((Number) it.get("id")).longValue())).map(it -> String.valueOf(it.get(NAME))).sorted().toList();
    }

    private Collection<Long> alone(long org) {
        return List.of(org);
    }

    private EruptOrg org(String name, EruptOrg parent) {
        return this.save(() -> {
            EruptOrg org = new EruptOrg();
            org.setCode(name + "-" + mark);
            org.setName(name);
            org.setParentOrg(parent);
            return org;
        });
    }

    private EruptPost post(String name, int weight) {
        return this.save(() -> {
            EruptPost post = new EruptPost();
            post.setCode(name + "-" + mark);
            post.setName(name);
            post.setWeight(weight);
            return post;
        });
    }

    private EruptUser user(String name, EruptOrg org) {
        return this.save(() -> {
            EruptUser user = new EruptUser();
            user.setAccount(name + "-" + mark);
            user.setName(name);
            user.setIsAdmin(false);
            user.setStatus(true);
            user.setEruptOrg(org);
            return user;
        });
    }

    private Long row(String name, EruptUser owner, EruptOrg org) {
        return this.save(() -> {
            RowPowerModel row = new RowPowerModel();
            row.setName(name);
            row.setOwner(new EruptUserVo(owner.getId()));
            row.setOrg(org);
            // the clerk's row is open, every other closed
            row.setKind(owner == clerk ? "open" : "closed");
            return row;
        }).getId();
    }

    private Long note(String name, EruptUser creator) {
        return this.save(() -> {
            RowPowerSelfModel note = new RowPowerSelfModel();
            note.setName(name);
            note.setCreateUser(new EruptUserVo(creator.getId()));
            return note;
        }).getId();
    }

    private <T extends BaseModel> T save(java.util.function.Supplier<T> make) {
        return transactionTemplate.execute(tx -> {
            T one = make.get();
            eruptDao.persist(one);
            created.push(one);
            return one;
        });
    }

    // what a role says of a model's rows, by role: the stand-in of a RolePower for the reach worked out without a session
    private static final Map<EruptRole, List<Rule>> RULES = new IdentityHashMap<>();

    private record Rule(String erupt, RolePower.Row row) {
    }

    private static Rule rule(String erupt, Scope scope, String owner) {
        return new Rule(erupt, new RolePower.Row(scope, owner));
    }

    private static Rule asking(Scope scope, String owner, String where) {
        return new Rule(ERUPT, new RolePower.Row(scope, owner, List.of(), where));
    }

    private String condition(EruptUser user, EruptModel model) {
        return UpmsRowPowerHandler.condition(user, model, (role, erupt) -> RULES.getOrDefault(role, List.of()).stream()
                .filter(it -> erupt.equals(it.erupt())).map(Rule::row).findFirst().orElse(null), this::alone);
    }

    private static EruptRole role(boolean opensModel, Rule... rules) {
        EruptRole role = new EruptRole();
        role.setStatus(true);
        EruptMenu menu = new EruptMenu();
        menu.setValue(opensModel ? ERUPT + "?from=test" : "SomethingElse");
        role.setMenus(Set.of(menu));
        RULES.put(role, List.of(rules));
        return role;
    }

    private static EruptUser member(Long id, EruptRole... roles) {
        EruptUser user = new EruptUser();
        user.setId(id);
        user.setIsAdmin(false);
        user.setRoles(new HashSet<>(Arrays.asList(roles)));
        return user;
    }

}
