package xyz.erupt.test.upms;

import com.google.gson.JsonObject;
import com.zaxxer.hikari.HikariDataSource;
import jakarta.annotation.Resource;
import jakarta.persistence.EntityManager;
import org.hibernate.Session;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import xyz.erupt.core.config.GsonFactory;
import xyz.erupt.core.context.MetaContext;
import xyz.erupt.core.context.MetaUser;
import xyz.erupt.annotation.sub_field.ViewType;
import xyz.erupt.annotation.config.QueryExpression;
import xyz.erupt.annotation.fun.FieldPowerHandler.Access;
import xyz.erupt.annotation.fun.FieldPowerHandler.Scene;
import xyz.erupt.annotation.query.Condition;
import xyz.erupt.core.exception.EruptWebApiRuntimeException;
import xyz.erupt.core.invoke.FieldPowerInvoke;
import xyz.erupt.core.module.MetaUserinfo;
import xyz.erupt.core.service.EruptCoreService;
import xyz.erupt.core.service.EruptModifyService;
import xyz.erupt.core.service.EruptService;
import xyz.erupt.core.view.TableQuery;
import xyz.erupt.core.widget.EruptWidget;
import xyz.erupt.core.i18n.I18nTranslate;
import xyz.erupt.job.model.EruptJobLog;
import xyz.erupt.linq.lambda.LambdaSee;
import xyz.erupt.monitor.constant.MonitorConstant;
import xyz.erupt.monitor.widget.ServerConfig;
import xyz.erupt.notice.channel.EruptInternalNotice;
import xyz.erupt.notice.constant.NoticeStatus;
import xyz.erupt.notice.model.NoticeLog;
import xyz.erupt.notice.model.NoticeLogDetail;
import xyz.erupt.test.EruptApplicationTests;
import xyz.erupt.test.upms.model.WidgetModel;
import xyz.erupt.upms.constant.EruptReqHeaderConst;
import xyz.erupt.upms.constant.SessionKey;
import xyz.erupt.upms.handler.UpmsFieldPowerHandler;
import xyz.erupt.upms.model.EruptBoard;
import xyz.erupt.upms.model.EruptMenu;
import xyz.erupt.upms.model.EruptRole;
import xyz.erupt.upms.model.EruptUser;
import xyz.erupt.upms.model.EruptUserVo;
import xyz.erupt.upms.model.log.EruptLoginLog;
import xyz.erupt.upms.model.log.EruptOperateLog;
import xyz.erupt.upms.model.online.EruptOnline;
import xyz.erupt.upms.service.EruptBoardService;
import xyz.erupt.upms.service.EruptSessionService;
import xyz.erupt.upms.service.EruptWidgetService;
import xyz.erupt.upms.spi.RolePower;
import xyz.erupt.upms.tenant.UpmsTenantSessions;
import xyz.erupt.upms.vo.BoardVo;
import xyz.erupt.upms.vo.WidgetTile;
import xyz.erupt.upms.vo.WidgetVo;
import xyz.erupt.upms.widget.DataConfig;
import xyz.erupt.upms.widget.DataConfig.Filter;
import xyz.erupt.upms.widget.DataWidget;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static java.util.Map.entry;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Home widgets: a widget bound to a menu exists only for users holding that menu, save on
 * the home page, which the super administrator arranges for everyone.
 */
class WidgetTest extends EruptApplicationTests {

    private static final String ONLINE = "upms.online", GREETING = "upms.greeting", LOGIN_LOG = EruptLoginLog.class.getSimpleName(),
            JOB_LOG = EruptJobLog.class.getSimpleName();

    // what the modules offer beyond the home page a user starts from, to be picked from the list
    private static final String RECENT_NOTICES = "notice.recent";

    private static final String DATA = "upms.data", ORDER = WidgetModel.class.getSimpleName();

    private static final String AMOUNT = LambdaSee.field(WidgetModel::getAmount), STAGE = LambdaSee.field(WidgetModel::getStage), BUYER = LambdaSee.field(WidgetModel::getBuyer),
            PAID = LambdaSee.field(WidgetModel::getPaid), ORDERED = LambdaSee.field(WidgetModel::getOrdered), SERVER = "monitor.server";

    private static final String HOME = EruptBoard.HOME, KEEPER = EruptBoard.EDIT_PERMISSION,
            SUPER = "super";

    private static final Map<String, EruptWidget.Kind> PICKS = Map.ofEntries(
            entry("upms.users", EruptWidget.Kind.STAT), entry("upms.operate-log", EruptWidget.Kind.LIST), entry("notice.announcement", EruptWidget.Kind.LIST),
            entry(RECENT_NOTICES, EruptWidget.Kind.LIST), entry("job.recent", EruptWidget.Kind.LIST), entry("job.count", EruptWidget.Kind.STAT),
            entry("ai.chats", EruptWidget.Kind.LIST), entry(DATA, EruptWidget.Kind.DATA), entry("monitor.system", EruptWidget.Kind.LIST),
            entry("monitor.disk", EruptWidget.Kind.STAT));

    @Resource
    private EruptWidgetService eruptWidgetService;

    @Resource
    private EruptBoardService eruptBoardService;

    @Resource
    private DataWidget dataWidget;

    @Resource
    private EruptService eruptService;

    @Resource
    private EruptModifyService eruptModifyService;

    @Resource
    private DataSource dataSource;

    @Resource
    private UpmsTenantSessions tenantSessions;

    @Resource
    private ObjectProvider<EruptWidget<?>> eruptWidgets;

    @Resource
    private EruptSessionService eruptSessionService;

    @Resource
    private TransactionTemplate transactionTemplate;

    @Resource
    private UpmsFieldPowerHandler fieldPowerHandler;

    private final String mark = UUID.randomUUID().toString().substring(0, 8);

    private final List<EruptUser> created = new ArrayList<>();

    private EruptUser alice, bob;

    @BeforeEach
    void setUp() {
        alice = user("alice");
        bob = user("bob");
    }

    @AfterEach
    void cleanUp() {
        MetaContext.remove();
        RequestContextHolder.resetRequestAttributes();
        transactionTemplate.executeWithoutResult(tx -> created.forEach(it -> eruptDao.delete(eruptDao.getEntityManager().merge(it))));
    }

    @Test
    void aMenuWidgetExistsOnlyForItsMenu() {
        as(alice);
        assertTrue(codes().contains(GREETING), "a widget without a menu is everyone's");
        assertFalse(codes().contains(ONLINE));
        assertThrows(EruptWebApiRuntimeException.class, () -> eruptWidgetService.data(ONLINE, null), "not listed, not answered");
        as(bob, EruptOnline.class.getSimpleName());
        assertTrue(codes().contains(ONLINE));
        assertEquals(1, ((List<?>) eruptWidgetService.data(ONLINE, null)).size());
        assertNull(eruptWidgetService.data(GREETING, null), "the page draws it from what it holds itself");
    }

    @Test
    void listedWidgetsCarryWhatThePageNeeds() {
        as(alice);
        as(alice, LOGIN_LOG);
        List<WidgetVo> widgets = eruptWidgetService.list();
        assertEquals(List.of(DATA, GREETING), widgets.stream().limit(2).map(WidgetVo::code).toList(), "business data first, the rest in the order a new layout lays them out");
        assertEquals(new EruptWidget.Size(24, 2, 12, 2, EruptWidget.Resize.WIDTH), widgets.stream().filter(it -> GREETING.equals(it.code())).findFirst().orElseThrow().size());
        WidgetVo log = widgets.stream().filter(it -> "upms.login-log".equals(it.code())).findFirst().orElseThrow();
        assertEquals(List.of("upms", EruptWidget.Kind.LIST, LOGIN_LOG), List.of(log.module(), log.kind(), log.menu()), "the module is read off the package");
        assertEquals(new EruptWidget.Size(6, 2, 4, 2), new EruptWidget.Size(6, 2), "left unsaid, a tile shrinks to a number card and no further");
        assertEquals(EruptWidget.Resize.BOTH, log.size().resize(), "a size given is one to be dragged");
        Map<EruptWidget.Resize, List<String>> sides = widgets.stream().collect(Collectors.groupingBy(it -> it.size().resize(), Collectors.mapping(WidgetVo::code, Collectors.toList())));
        assertEquals(List.of(GREETING), sides.get(EruptWidget.Resize.WIDTH), "a line of text has a height of its own");
        assertTrue(sides.get(EruptWidget.Resize.NONE).containsAll(List.of("upms.menus", "upms.security")), "a number card comes in one size: " + sides);
        assertTrue(widgets.stream().filter(it -> EruptWidget.Resize.NONE == it.size().resize()).allMatch(it -> 2 == it.size().rows()), "and only number cards do");
    }

    @Test
    void theHomePageHasOneLayoutOfTheSuperAdministrators() {
        try {
            as(bob, KEEPER);
            assertFalse(eruptBoardService.board(HOME).keeper());
            assertThrows(EruptWebApiRuntimeException.class, () -> save(HOME, layout(0)), "not of who looks after the workbenches");
            assertThrows(EruptWebApiRuntimeException.class, () -> save(HOME, null));
            as(alice, SUPER);
            assertTrue(eruptBoardService.board(HOME).keeper());
            assertNull(shared(HOME), "nothing arranged yet");
            save(HOME, layout(0));
            save(HOME, layout(2));
            assertEquals(2, x(shared(HOME)), "saved over, not twice");
            as(bob);
            assertEquals(2, x(shared(HOME)), "everyone's");
            as(alice, SUPER);
            WidgetTile greeting = tile("a", GREETING, 0), vast = tile("b", GREETING, 0);
            vast.setTitle("x".repeat(64 * 1024));
            for (WidgetTile bad : Arrays.asList(null, tile(null, GREETING, 0), tile("a", GREETING, 0), vast)) {
                assertThrows(EruptWebApiRuntimeException.class, () -> save(HOME, Arrays.asList(greeting, bad)));
            }
            for (BoardVo.Layout bad : List.of(new BoardVo.Layout(null, 300), new BoardVo.Layout(layout(0), 1))) assertThrows(EruptWebApiRuntimeException.class, () -> eruptBoardService.save(HOME, bad));
            assertEquals(2, x(shared(HOME)), "refused whole");
            eruptBoardService.save(HOME, new BoardVo.Layout(layout(2), 0));
            assertEquals(0, eruptBoardService.board(HOME).shared().refresh(), "the page's own pace");
        } finally {
            as(alice, SUPER);
            save(HOME, null);
        }
        assertNull(shared(HOME), "back to the welcome page");
    }

    // one field changed in a form that opened empty would send that field alone, and be refused for the others
    @Test
    void aFormOpensWithWhatItsTileStartsWith() {
        as(alice, MonitorConstant.MENU_SERVER);
        WidgetVo server = eruptWidgetService.list().stream().filter(it -> SERVER.equals(it.code())).findFirst().orElseThrow();
        JsonObject initial = new JsonObject();
        server.form().getEruptModel().getEruptFieldModels().stream().filter(it -> null != it.getValue()).forEach(it -> initial.add(it.getFieldName(), GsonFactory.getGson().toJsonTree(it.getValue())));
        assertFalse(initial.isEmpty());
        assertEquals(((List<?>) eruptWidgetService.data(SERVER, null)).size(), ((List<?>) eruptWidgetService.data(SERVER, initial)).size(), "shows what a tile nobody set up does");
    }

    @Test
    void aTileKeepsItsIconAndColor() {
        as(alice, SUPER);
        WidgetTile tile = tile("a", GREETING, 0);
        tile.setIcon("fa fa-trophy");
        tile.setHue(WidgetTile.Hue.PINK);
        save(HOME, List.of(tile));
        WidgetTile kept = shared(HOME).get(0), copy = kept.with(new JsonObject());
        save(HOME, null);
        assertEquals(List.of("fa fa-trophy", WidgetTile.Hue.PINK), List.of(kept.getIcon(), kept.getHue()));
        assertEquals(List.of(kept.getIcon(), kept.getHue()), List.of(copy.getIcon(), copy.getHue()), "sent without some of its settings too");
    }

    // What a keeper saves holds only the widgets on their page. A widget they may not see stays in the layout
    // as it was: taken out, it would be gone for those who may see it, and nobody would have been told
    @Test
    void aSaveKeepsTheWidgetsTheSaverMayNotSee() {
        String online = EruptOnline.class.getSimpleName();
        workbench(code -> {
            as(alice, KEEPER, online);
            save(code, List.of(tile("a", GREETING, 0), tile("b", ONLINE, 9)));
            as(bob, KEEPER);
            save(code, layout(3));
            save(code, layout(4));
            assertEquals(List.of(GREETING), shared(code).stream().map(WidgetTile::getCode).toList(), "a tile that is not theirs is not sent");
            assertThrows(EruptWebApiRuntimeException.class, () -> eruptBoardService.data(ONLINE, "b", null), "nor answered by its id: that is for the home page");
            as(alice, KEEPER, online);
            assertEquals(List.of(4, 9), shared(code).stream().map(WidgetTile::getX).toList(), "it stays, once");
            save(code, layout(1));
            assertEquals(1, shared(code).size(), "who may see a widget takes it out");
            save(code, List.of(tile("c", "gone-" + mark, 0)));
            as(bob, KEEPER);
            save(code, layout(2));
            assertEquals(1, shared(code).size(), "what no module offers is nobody's to keep");
        });
    }

    // A workbench opens to who holds a menu of it and to who looks after the workbenches, nobody else, not by
    // its code either. It is laid out once, by its keeper, for all of them
    @Test
    void aWorkbenchOpensToItsMenuAndHasOneLayout() {
        EruptBoard board = transactionTemplate.execute(tx -> {
            EruptBoard it = new EruptBoard();
            it.setCode("wb-" + mark);
            it.setName("Sales");
            eruptDao.persist(it);
            return it;
        });
        String code = board.getCode();
        try {
            EruptBoard typed = new EruptBoard();
            typed.setCode(LOGIN_LOG);
            eruptBoardService.beforeAdd(typed);
            assertNotEquals(LOGIN_LOG, typed.getCode(), "a code is made, never taken: it becomes a menu value, where another page's name would pass for that page");
            as(user("carol"));
            assertNull(eruptBoardService.board(code), "no menu of it");
            assertEquals(List.of(HOME), eruptBoardService.boards().stream().map(BoardVo::code).toList());
            assertNull(eruptBoardService.board("nope-" + mark), "and a code nobody defined is answered the same");
            assertThrows(EruptWebApiRuntimeException.class, () -> save(code, layout(0)), "nor written to");
            assertThrows(EruptWebApiRuntimeException.class, () -> save("nope-" + mark, layout(0)), "a board is defined, never made by a save");
            as(bob, code);
            assertNull(eruptBoardService.board(code), "a menu of another type that happens to carry the code opens nothing");

            board(bob, code);
            assertEquals(Arrays.asList("Sales", null, false), Arrays.asList(eruptBoardService.board(code).name(), shared(code), eruptBoardService.board(code).keeper()));
            assertThrows(EruptWebApiRuntimeException.class, () -> save(code, layout(0)));
            assertEquals(List.of(HOME, code), eruptBoardService.boards().stream().map(BoardVo::code).toList(), "those one may open, the home page first");

            as(alice, KEEPER);
            assertTrue(eruptBoardService.board(code).keeper(), "arranged before it has a menu");
            save(code, layout(1));
            as(bob, EruptBoard.class.getSimpleName());
            assertNull(eruptBoardService.board(code), "the list of workbenches alone opens none");
            board(bob, code, EruptBoard.class.getSimpleName());
            assertEquals(1, x(shared(code)));
            assertFalse(eruptBoardService.board(code).keeper(), "seeing the list is not editing it");
            assertThrows(EruptWebApiRuntimeException.class, () -> save(code, layout(5)));
            assertThrows(EruptWebApiRuntimeException.class, () -> save(code, null));
            as(alice, KEEPER);
            save(code, layout(3));
            board(bob, code);
            assertEquals(3, x(shared(code)));

            transactionTemplate.executeWithoutResult(tx -> eruptDao.lambdaQuery(EruptBoard.class).eq(EruptBoard::getCode, code).one().setStatus(false));
            assertNull(eruptBoardService.board(code), "switched off");
            assertEquals(List.of(HOME), eruptBoardService.boards().stream().map(BoardVo::code).toList());
        } finally {
            drop(board);
        }
    }

    // A tenant is given the platform's workbench until its keeper arranges one of its own, and again once that is given up.
    // What it does stays its own: the platform and the next tenant see none of it
    @Test
    void aTenantArrangesAWorkbenchOfItsOwn() {
        String tenant = "board-" + mark, other = "other-" + mark;
        workbench(code -> {
            as(alice, KEEPER);
            save(code, layout(3));
            within(tenant, () -> {
                as(tenant, bob, KEEPER);
                assertNull(eruptBoardService.board(code), "the platform's is not a tenant's to look after without a menu of it");
                assertThrows(EruptWebApiRuntimeException.class, () -> save(code, layout(7)));
                board(tenant, bob, code, KEEPER);
                assertEquals(3, x(shared(code)), "starts from the platform's");
                assertEquals(List.of(HOME, code), eruptBoardService.boards().stream().map(BoardVo::code).toList());
                assertFalse(eruptBoardService.board(code).kept(), "nothing of its own to give up");
                save(code, null);
                assertEquals(3, x(shared(code)), "nor the platform's");
                save(code, layout(7));
                save(code, layout(8));
                assertEquals(8, x(shared(code)));
                assertTrue(eruptBoardService.board(code).kept() && eruptBoardService.board(code).brought(), "and can be given up");
                assertEquals(List.of(HOME, code), eruptBoardService.boards().stream().map(BoardVo::code).toList(), "listed once");
            });
            within(other, () -> {
                board(other, bob, code);
                assertEquals(3, x(shared(code)));
            });
            as(alice, KEEPER);
            assertEquals(3, x(shared(code)));
            assertEquals(1, eruptDao.lambdaQuery(EruptBoard.class).eq(EruptBoard::getCode, code).count());
            save(code, null);
            assertNull(shared(code));
            assertEquals("Sales", eruptBoardService.board(code).name(), "a workbench given up is still one");
            within(tenant, () -> {
                board(tenant, bob, code, KEEPER);
                assertEquals(8, x(shared(code)));
                transactionTemplate.executeWithoutResult(tx -> eruptDao.lambdaQuery(EruptBoard.class).eq(EruptBoard::getCode, code).one().setStatus(false));
                assertNull(eruptBoardService.board(code), "switched off for itself");
                transactionTemplate.executeWithoutResult(tx -> eruptDao.lambdaQuery(EruptBoard.class).eq(EruptBoard::getCode, code).one().setStatus(true));
                save(code, null);
                assertEquals(0, eruptDao.lambdaQuery(EruptBoard.class).eq(EruptBoard::getCode, code).count());
                assertNotNull(eruptBoardService.board(code), "the platform's again");
            });
        });
    }

    // a second connection for the platform's rows would hang the requests of a tenant that came together
    @Test
    void aTenantReadsThePlatformOnItsOwnConnection() {
        String tenant = "read-" + mark;
        within(tenant, () -> {
            as(tenant, bob);
            transactionTemplate.executeWithoutResult(tx -> assertSame(connection(eruptDao.getEntityManager()), tenantSessions.readAs(null, em -> {
                assertEquals(1, eruptDao.lambdaQuery(em, EruptBoard.class).eq(EruptBoard::getCode, "accounts").count(), "and sees the platform's");
                return connection(em);
            })));
            assertEquals(0, eruptDao.lambdaQuery(EruptBoard.class).eq(EruptBoard::getCode, "accounts").count(), "the session stays the tenant's");
        });
    }

    private static Connection connection(EntityManager em) {
        return em.unwrap(Session.class).doReturningWork(it -> it.unwrap(Connection.class));
    }

    // its widgets are shown whatever menus the reader holds, so no other tenant is given them
    @Test
    void aHomePageIsNeverAnotherTenants() {
        String tenant = "home-" + mark;
        try {
            as(alice, SUPER);
            save(HOME, layout(2));
            within(tenant, () -> {
                as(tenant, bob, SUPER);
                assertNull(shared(HOME));
                assertThrows(EruptWebApiRuntimeException.class, () -> eruptBoardService.data(GREETING, "a", null));
                save(HOME, layout(5));
                assertEquals(5, x(shared(HOME)));
            });
            as(alice, SUPER);
            assertEquals(2, x(shared(HOME)));
            TableQuery listed = new TableQuery();
            listed.setPageIndex(1);
            listed.setPageSize(100);
            assertTrue(eruptService.getEruptData(EruptCoreService.getErupt(EruptBoard.class.getSimpleName()), listed, null).getList().stream()
                    .noneMatch(it -> HOME.equals(it.get("code"))), "no workbench, not listed");
        } finally {
            tenantSessions.runAs(tenant, em -> eruptDao.lambdaQuery(em, EruptBoard.class).eq(EruptBoard::getCode, HOME).delete());
            as(alice, SUPER);
            save(HOME, null);
        }
    }

    // renaming a workbench in the list leaves how it is arranged alone
    @Test
    void aWorkbenchRenamedStaysArranged() {
        workbench(code -> {
            as(alice, KEEPER);
            save(code, layout(3));
            JsonObject row = new JsonObject();
            row.addProperty("id", eruptDao.lambdaQuery(EruptBoard.class).eq(EruptBoard::getCode, code).one().getId());
            row.addProperty("name", "Renamed");
            row.addProperty("status", true);
            eruptModifyService.updateEruptData(EruptCoreService.getErupt(EruptBoard.class.getSimpleName()), row);
            assertEquals(List.of("Renamed", 3), List.of(eruptBoardService.board(code).name(), x(shared(code))));
        });
    }

    // The workbench a module brings is laid out by its file until somebody arranges it, in every tenant
    @Test
    void aModuleBringsItsWorkbench() {
        String code = "accounts", title = "board.logins", logins = EruptLoginLog.class.getSimpleName();
        String[] menus = {KEEPER, logins, EruptUser.class.getSimpleName(), EruptOnline.class.getSimpleName(), EruptOperateLog.class.getSimpleName()};
        as(alice, menus);
        assertEquals(1, eruptDao.lambdaQuery(EruptBoard.class).eq(EruptBoard::getCode, code).count());
        eruptBoardService.seed();
        assertEquals(1, eruptDao.lambdaQuery(EruptBoard.class).eq(EruptBoard::getCode, code).count(), "listed once");
        List<WidgetTile> brought = shared(code);
        assertEquals(List.of(300, false, true), List.of(eruptBoardService.board(code).shared().refresh(), eruptBoardService.board(code).kept(), eruptBoardService.board(code).brought()));
        WidgetTile number = brought.stream().filter(it -> I18nTranslate.$translate(title).equals(it.getTitle())).findFirst().orElseThrow();
        assertNotEquals(title, number.getTitle(), "said in the reader's language");
        try {
            save(code, List.of(number));
            assertTrue(eruptDao.lambdaQuery(EruptBoard.class).eq(EruptBoard::getCode, code).one().getConfig().contains(title), "kept in every one");
            eruptBoardService.seed();
            assertEquals(1, shared(code).size(), "arranged, it stays so");
            assertTrue(eruptBoardService.board(code).kept() && eruptBoardService.board(code).brought(), "and can be given up");
            board(bob, code, logins);
            assertEquals(List.of(number.getX(), number.getCols()), places(code), "for a reader too");
            as(alice, menus);
            within("brought-" + mark, () -> {
                board("brought-" + mark, alice, code, menus);
                assertEquals(1, shared(code).size(), "a tenant starts from it as the platform arranged it");
            });
        } finally {
            as(alice, menus);
            save(code, null);
        }
        assertEquals(brought.size(), shared(code).size(), "given up, back to what the module brings");
        board(bob, code, logins);
        assertEquals(List.of(0, 24, 0, 24), places(code), "a reader's rows close up over what is not theirs to see");
        as(alice, KEEPER, logins);
        assertEquals(List.of(12, 6, 0, 16), places(code), "the keeper sees the places everyone is given");
    }

    private List<Integer> places(String code) {
        return shared(code).stream().flatMap(it -> Stream.of(it.getX(), it.getCols())).toList();
    }

    // a module that is not here leaves neither a hole nor a tile to be set up
    @Test
    void aWorkbenchBroughtFillsTheRowsOfWhatIsNotHere() {
        EruptBoard board = new EruptBoard();
        board.setCode("stand-in");
        board.setName("Status");
        transactionTemplate.executeWithoutResult(tx -> eruptDao.persist(board));
        try {
            as(alice, KEEPER);
            assertEquals(List.of(0, 12, 12, 12), places(board.getCode()));
        } finally {
            transactionTemplate.executeWithoutResult(tx -> eruptDao.delete(eruptDao.getEntityManager().merge(board)));
        }
    }

    @Test
    void aListWidgetKeepsToTheRowsTheRoleSees() {
        EruptRole role = transactionTemplate.execute(tx -> {
            EruptRole it = new EruptRole();
            it.setCode(mark);
            it.setName(mark);
            it.setStatus(true);
            eruptDao.persist(it);
            EruptUser user = eruptDao.getEntityManager().merge(alice);
            user.setRoles(new HashSet<>(Set.of(it)));
            for (String name : List.of(alice.getName(), bob.getName())) {
                EruptLoginLog log = new EruptLoginLog();
                log.setUserName(name + mark);
                log.setLoginTime(new Date());
                log.setToken(name + mark);
                eruptDao.persist(log);
            }
            return it;
        });
        String key = role.getId() + "#" + LOGIN_LOG;
        StandInRolePower.ROWS.put(key, new RolePower.Row(RolePower.Scope.ALL, null, List.of(), LOGIN_LOG + ".userName = '" + alice.getName() + mark + "'"));
        try {
            as(alice, LOGIN_LOG);
            assertEquals(List.of(alice.getName() + mark), ((List<?>) eruptWidgetService.data("upms.login-log", null)).stream()
                    .map(it -> ((EruptWidget.Row) it).title()).toList());
        } finally {
            StandInRolePower.ROWS.remove(key);
            transactionTemplate.executeWithoutResult(tx -> {
                eruptDao.lambdaQuery(EruptLoginLog.class).like(EruptLoginLog::getToken, mark).list().forEach(eruptDao::delete);
                eruptDao.getEntityManager().merge(alice).setRoles(new HashSet<>());
                eruptDao.delete(eruptDao.getEntityManager().merge(role));
            });
        }
    }

    // a tile to pick shows a page's data, so it is bound to that page's menu: without the menu it is neither listed nor answered
    @Test
    void aWidgetToPickFollowsItsMenu() {
        List<EruptWidget<?>> picks = eruptWidgets.stream().filter(it -> !it.preset()).toList();
        assertEquals(PICKS, picks.stream().collect(Collectors.toMap(EruptWidget::code, EruptWidget::kind)));
        List<EruptWidget<?>> bound = picks.stream().filter(it -> !it.menu().isEmpty()).toList();
        assertEquals(PICKS.size() - 2, bound.size(), "all but one's own message box, which is everyone's like the unread count, and business data, bound to the menu of its table");
        as(alice);
        assertEquals(List.of(DATA, RECENT_NOTICES), codes().stream().filter(PICKS::containsKey).toList());
        for (EruptWidget it : bound) {
            assertThrows(EruptWebApiRuntimeException.class, () -> eruptWidgetService.data(it.code(), null), it.code());
        }
        as(alice, bound.stream().map(EruptWidget::menu).toArray(String[]::new));
        assertTrue(codes().containsAll(PICKS.keySet()));
        for (EruptWidget<?> it : bound) {
            assertInstanceOf(List.class, eruptWidgetService.data(it.code(), null), it.code());
        }
    }

    // what users keep comes and goes as a widget, under the same menu rule as one written in code
    @Test
    void aProviderOffersWhatIsThereNow() {
        String made = "made-" + mark;
        StandInWidgets.OFFERED.add(new StandInWidgets.Made(made, LOGIN_LOG));
        try {
            as(alice);
            assertFalse(codes().contains(made));
            assertThrows(EruptWebApiRuntimeException.class, () -> eruptWidgetService.data(made, null));
            as(alice, LOGIN_LOG);
            assertTrue(codes().contains(made));
            assertEquals(made, eruptWidgetService.data(made, null));
        } finally {
            StandInWidgets.OFFERED.clear();
        }
        assertFalse(codes().contains(made));
    }

    // the message box is one's own: a notice sent to bob is not in alice's tile
    @Test
    void recentNoticesAreOnesOwn() {
        List<NoticeLogDetail> sent = transactionTemplate.execute(tx -> Stream.of(alice, bob).map(to -> {
            NoticeLog log = new NoticeLog();
            log.setTitle(to.getName() + mark);
            log.setContent(mark);
            eruptDao.persist(log);
            NoticeLogDetail detail = new NoticeLogDetail();
            detail.setNoticeLog(log);
            detail.setChannel(EruptInternalNotice.class.getSimpleName());
            detail.setReceiveUser(new EruptUserVo(to.getId()));
            detail.setSuccess(true);
            detail.setStatus(NoticeStatus.UNREAD);
            eruptDao.persist(detail);
            return detail;
        }).toList());
        try {
            as(alice);
            assertEquals(List.of(alice.getName() + mark), ((List<?>) eruptWidgetService.data(RECENT_NOTICES, null)).stream()
                    .map(it -> ((EruptWidget.Row) it).title()).toList());
        } finally {
            transactionTemplate.executeWithoutResult(tx -> sent.forEach(it -> {
                eruptDao.delete(eruptDao.getEntityManager().merge(it));
                eruptDao.delete(eruptDao.getEntityManager().merge(it.getNoticeLog()));
            }));
        }
    }

    // a role may mask a column: the cell then holds the mark in place of a flag or a time, and the tile shows it rather than fail
    @Test
    void aMaskedColumnShowsItsMark() {
        EruptJobLog log = transactionTemplate.execute(tx -> {
            EruptJobLog it = new EruptJobLog();
            it.setStatus(true);
            it.setStartTime(new Date());
            eruptDao.persist(it);
            return it;
        });
        try {
            as(alice, JOB_LOG);
            String token = "widget-" + mark + "-" + alice.getId();
            fieldPowerHandler.storeRules(Map.of(JOB_LOG, Stream.of(LambdaSee.field(EruptJobLog::getStatus), LambdaSee.field(EruptJobLog::getStartTime))
                    .collect(Collectors.toMap(it -> it, it -> Map.of(Scene.LIST, Access.MASKED)))), token, 10);
            MetaContext.registerToken(token);
            EruptWidget.Row row = (EruptWidget.Row) ((List<?>) eruptWidgetService.data("job.recent", null)).get(0);
            assertEquals(FieldPowerInvoke.MARK, row.desc());
            assertEquals(FieldPowerInvoke.MARK, row.time());
        } finally {
            transactionTemplate.executeWithoutResult(tx -> eruptDao.delete(eruptDao.getEntityManager().merge(log)));
        }
    }

    // ---------- business data ----------

    @Test
    void aTableIsCountedAddedUpAndListed() {
        ordered(() -> {
            as(alice, ORDER);
            assertTrue(dataWidget.tables().contains(ORDER));
            assertEquals(3L, ((Number) ask(orders()).value()).longValue());
            DataConfig open = orders(filter(STAGE, "open"));
            assertEquals(2L, ((Number) ask(open).value()).longValue());
            assertEquals(List.of("Open"), ask(open).where(), "named in the words of its value");
            open.setTotal(AMOUNT);
            DataWidget.Answer sum = ask(open);
            TableQuery query = new TableQuery();
            query.setCondition(new ArrayList<>(List.of(new Condition(STAGE, "open", QueryExpression.EQ))));
            assertEquals(eruptService.getEruptAggregate(EruptCoreService.getErupt(ORDER), query).get(AMOUNT), sum.value(), "the total of the table's own page");
            assertEquals(List.of("Amount", 50L), List.of(sum.total(), ((Number) sum.value()).longValue()));

            DataConfig list = orders();
            list.setShow(DataConfig.Show.LIST);
            list.setRows(2);
            DataWidget.Answer first = ask(list);
            assertEquals(List.of("Buyer", "Amount", "Stage", "Paid"), first.columns().stream().map(DataWidget.Column::title).toList(), "the first columns of the page");
            assertEquals(List.of(ViewType.TEXT, ViewType.NUMBER, ViewType.TEXT, ViewType.BOOLEAN), first.columns().stream().map(DataWidget.Column::type).toList(), "each its own type");
            assertEquals(2, first.rows().size());
            assertEquals(3L, ((Number) first.value()).longValue(), "out of how many");
            assertEquals(new DataWidget.Cell("Open", "#f00"), first.rows().get(0).get(2), "a choice by its label and colour");
            list.setColumns(List.of(STAGE, BUYER, "nope"));
            assertEquals(List.of("Stage", "Buyer"), ask(list).columns().stream().map(DataWidget.Column::title).toList(), "in the order picked");
        });
    }

    @Test
    void rollingDaysAreCountedFromToday() {
        ordered(() -> {
            as(alice, ORDER);
            DataWidget.Answer today = ask(orders(days(1)));
            assertEquals(List.of(1L, 1L), List.of(((Number) today.value()).longValue(), ((Number) today.before()).longValue()), "and yesterday to compare");
            DataWidget.Answer week = ask(orders(days(7)));
            assertEquals(List.of(2L, 1L), List.of(((Number) week.value()).longValue(), ((Number) week.before()).longValue()));
            assertNull(ask(orders()).before(), "nothing to compare without days");
            assertThrows(EruptWebApiRuntimeException.class, () -> ask(orders(days(0))));
        });
    }

    // a user sent another's tile, or making one up, is answered as on the table's page or not at all
    @Test
    void aTileShowsNoMoreThanTheTablesPage() {
        as(alice, LOGIN_LOG);
        assertThrows(EruptWidgetService.Refused.class, () -> ask(orders()), "no menu of the table");
        assertFalse(dataWidget.tables().contains(ORDER));
        ordered(() -> {
            as(alice, ORDER);
            rule(alice, Map.of(AMOUNT, Access.HIDDEN));
            DataConfig sum = orders();
            sum.setTotal(AMOUNT);
            assertThrows(EruptWidgetService.Refused.class, () -> ask(sum), "a total of what is hidden");
            assertThrows(EruptWebApiRuntimeException.class, () -> ask(orders(filter(AMOUNT, 10))), "narrowed by what is hidden: not the number of everything");
            assertThrows(EruptWebApiRuntimeException.class, () -> ask(orders(filter("nope", 10))));
            assertThrows(EruptWebApiRuntimeException.class, () -> ask(orders(filter(PAID, true))), "not a condition of the search bar");
            assertThrows(EruptWebApiRuntimeException.class, () -> ask(orders(filter(STAGE, List.of()))), "a condition without a value would be dropped");
            DataConfig list = orders();
            list.setShow(DataConfig.Show.LIST);
            list.setColumns(List.of(BUYER, AMOUNT));
            assertEquals(List.of("Buyer"), ask(list).columns().stream().map(DataWidget.Column::title).toList());
            // what a role hides is read once a request
            as(alice, ORDER);
            rule(alice, Map.of(AMOUNT, Access.MASKED));
            assertThrows(EruptWebApiRuntimeException.class, () -> ask(sum), "nor of what is masked");
            assertEquals(FieldPowerInvoke.MARK, ask(list).rows().get(0).get(1).value());
        });
    }

    // Settings are read by everyone the layout is for: who may not open the table is not sent the tile, who may not use
    // a condition is told which one it is and nothing of its value, and neither one's save takes it from the others
    @Test
    void theSettingsOfATileAreKeptFromWhoMayNotSeeThem() {
        List<WidgetTile> layout = List.of(tile("a", orders(filter(AMOUNT, 10), filter(STAGE, "open"))), tile("b", orders()), tile("c", new DataConfig()));
        workbench(code -> {
            as(alice, KEEPER, ORDER);
            save(code, layout);
            assertEquals(json(config(layout.get(0))), json(config(shared(code).get(0))), "two tiles of one widget, each with settings of its own");
            as(bob, KEEPER);
            assertEquals(List.of("c"), shared(code).stream().map(WidgetTile::getId).toList(), "no menu of the table");
            save(code, shared(code));

            as(bob, KEEPER, ORDER);
            rule(bob, Map.of(AMOUNT, Access.HIDDEN));
            List<WidgetTile> seen = shared(code);
            assertEquals(Set.of("a", "b", "c"), seen.stream().map(WidgetTile::getId).collect(Collectors.toSet()));
            WidgetTile narrowed = seen.stream().filter(it -> "a".equals(it.getId())).findFirst().orElseThrow();
            Filter denied = config(narrowed).getFilters().get(0);
            assertEquals(Arrays.asList(AMOUNT, true, null), Arrays.asList(denied.getKey(), denied.isDenied(), denied.getValue()));
            assertThrows(EruptWebApiRuntimeException.class, () -> eruptWidgetService.data(DATA, narrowed.getConfig()));
            narrowed.setTitle("renamed");
            save(code, seen);

            as(alice, KEEPER, ORDER);
            WidgetTile kept = shared(code).stream().filter(it -> "a".equals(it.getId())).findFirst().orElseThrow();
            assertEquals("renamed", kept.getTitle());
            assertEquals(json(config(layout.get(0))), json(config(kept)));
        });
    }

    // What the super administrator puts on the home page is everyone's to see: no menu is asked for. Only what stands
    // there is answered, as it was saved, and only while it does
    @Test
    void theHomePageIsSeenByEveryone() {
        String online = EruptOnline.class.getSimpleName();
        WidgetTile users = tile("b", ONLINE, 9);
        try {
            as(alice, SUPER, ORDER, online);
            save(HOME, List.of(tile("a", orders(filter(STAGE, "open"))), users, tile("c", GREETING, 0)));
            assertTrue(shared(HOME).stream().noneMatch(WidgetTile::isGiven));

            as(bob);
            List<WidgetTile> seen = shared(HOME);
            assertEquals(List.of("a", "b", "c"), seen.stream().map(WidgetTile::getId).toList());
            assertEquals(List.of(true, true, false), seen.stream().map(WidgetTile::isGiven).toList());
            assertEquals(json(new DataConfig()), json(config(seen.get(0))), "nothing of what it asks is sent");
            assertFalse(eruptBoardService.board(HOME).blocked());
            WidgetVo listed = eruptBoardService.widgets().stream().filter(it -> ONLINE.equals(it.code())).findFirst().orElseThrow();
            assertTrue(listed.given() && !listed.preset(), "here to be drawn, not to be placed");
            assertFalse(codes().contains(ONLINE));

            assertNotNull(eruptBoardService.data(ONLINE, "b", null));
            List<String> where = ((DataWidget.Answer) eruptBoardService.data(DATA, "a", null)).where();
            assertEquals(1, where.size());
            assertEquals(where, ((DataWidget.Answer) eruptBoardService.data(DATA, "a", json(orders()))).where(), "what the browser sends changes nothing");
            assertThrows(EruptWidgetService.Refused.class, () -> ask(orders()), "the table is as closed as it was");
            assertThrows(EruptWebApiRuntimeException.class, () -> eruptWidgetService.data(ONLINE, null));
            assertThrows(EruptWebApiRuntimeException.class, () -> eruptBoardService.data(LOGIN_LOG, "b", null), "another widget under the id");
            assertThrows(EruptWebApiRuntimeException.class, () -> eruptBoardService.data(DATA, "z", json(orders())));

            as(alice, SUPER, ORDER, online);
            save(HOME, List.of(users));
            as(bob);
            assertThrows(EruptWebApiRuntimeException.class, () -> eruptBoardService.data(DATA, "a", null), "taken off the page");
        } finally {
            as(alice, SUPER);
            save(HOME, null);
        }
    }

    // a table gone with its module: the tile stays to be seen and taken off, for everyone
    @Test
    void aTableThatIsGoneLeavesATileThatSaysSo() {
        DataConfig gone = orders();
        gone.setErupt("Gone" + mark);
        as(alice, SUPER);
        save(HOME, List.of(tile("a", gone)));
        assertNull(config(shared(HOME).get(0)).getErupt());
        assertThrows(EruptWidgetService.Refused.class, () -> ask(gone));
        save(HOME, List.of());
        assertEquals(List.of(), shared(HOME));
        save(HOME, null);
    }

    // however many boards refresh at once, connections are left to sign in with
    @Test
    void tilesWaitTheirTurn() throws Exception {
        AtomicInteger now = new AtomicInteger(), most = new AtomicInteger();
        ExecutorService pool = Executors.newFixedThreadPool(20);
        List<Future<Integer>> asked = new ArrayList<>();
        for (int i = 0; i < 20; i++) {
            asked.add(pool.submit(() -> eruptWidgetService.queued(() -> {
                most.accumulateAndGet(now.incrementAndGet(), Math::max);
                try {
                    Thread.sleep(50);
                } catch (InterruptedException e) {
                    throw new IllegalStateException(e);
                }
                return now.decrementAndGet();
            })));
        }
        for (Future<Integer> it : asked) it.get();
        pool.shutdown();
        assertTrue(most.get() * 2 < dataSource.unwrap(HikariDataSource.class).getMaximumPoolSize(), most + " at once");
    }

    // settings a module's own form takes are held to the rules of its fields
    @Test
    void aFormsRulesHoldForATile() {
        as(alice, SUPER, MonitorConstant.MENU_SERVER);
        WidgetVo server = eruptWidgetService.list().stream().filter(it -> SERVER.equals(it.code())).findFirst().orElseThrow();
        assertFalse(server.once());
        assertTrue(server.form().getEruptModel().getEruptFieldMap().containsKey(LambdaSee.field(ServerConfig::getShown)));
        assertEquals(3, ((List<?>) eruptWidgetService.data(SERVER, null)).size(), "a new tile has what its fields start with");
        ServerConfig config = new ServerConfig();
        config.setShown(Set.of(ServerConfig.Usage.JVM));
        assertEquals(List.of("JVM"), ((List<?>) eruptWidgetService.data(SERVER, json(config))).stream().map(it -> ((EruptWidget.Stat) it).label()).toList());
        config.setShown(Set.of());
        assertThrows(EruptWidgetService.Refused.class, () -> eruptWidgetService.data(SERVER, json(config)));
        assertThrows(EruptWebApiRuntimeException.class, () -> save(HOME, List.of(tile("a", SERVER, 0).with(json(config)))));
    }

    private static DataConfig config(WidgetTile tile) {
        return GsonFactory.getGson().fromJson(tile.getConfig(), DataConfig.class);
    }

    // two saves of a first layout arriving together: one row is kept, and the layout stays readable
    @Test
    void aDoubleFirstSaveLeavesOneLayout() throws Exception {
        CountDownLatch go = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        List<Future<?>> saves = new ArrayList<>();
        for (int i = 0; i < 2; i++) {
            saves.add(pool.submit(() -> {
                as(alice, SUPER);
                go.await();
                try {
                    save(HOME, layout(0));
                } finally {
                    MetaContext.remove();
                    RequestContextHolder.resetRequestAttributes();
                }
                return null;
            }));
        }
        go.countDown();
        for (Future<?> save : saves) {
            try {
                save.get();
            } catch (ExecutionException lostTheRace) {
                // the constraint refused the second row
            }
        }
        pool.shutdown();
        as(alice, SUPER);
        assertEquals(1, shared(HOME).size());
        save(HOME, null);
        assertNull(shared(HOME));
    }

    private void save(String board, List<WidgetTile> tiles) {
        eruptBoardService.save(board, null == tiles ? null : new BoardVo.Layout(tiles, 300));
    }

    private List<WidgetTile> shared(String board) {
        BoardVo.Layout layout = eruptBoardService.board(board).shared();
        return null == layout ? null : layout.tiles();
    }

    // a workbench for as long as it is tried
    private void workbench(Consumer<String> trial) {
        EruptBoard board = transactionTemplate.execute(tx -> {
            EruptBoard it = new EruptBoard();
            it.setCode("wb-" + mark);
            it.setName("Sales");
            eruptDao.persist(it);
            return it;
        });
        try {
            trial.accept(board.getCode());
        } finally {
            drop(board);
        }
    }

    private void drop(EruptBoard board) {
        transactionTemplate.executeWithoutResult(tx -> eruptDao.lambdaQuery(EruptBoard.class).eq(EruptBoard::getCode, board.getCode()).list().forEach(eruptDao::delete));
    }

    private void within(String tenant, Runnable work) {
        tenantSessions.runBound(tenant, work);
    }

    private List<WidgetTile> layout(int x) {
        return List.of(tile("a", GREETING, x));
    }

    private int x(List<WidgetTile> layout) {
        return layout.get(0).getX();
    }

    private WidgetTile tile(String id, String code, int x) {
        WidgetTile tile = new WidgetTile();
        tile.setId(id);
        tile.setCode(code);
        tile.setX(x);
        tile.setY(0);
        return tile;
    }

    private WidgetTile tile(String id, DataConfig config) {
        return tile(id, DATA, 0).with(json(config));
    }

    private static JsonObject json(Object config) {
        return GsonFactory.getGson().toJsonTree(config).getAsJsonObject();
    }

    private DataWidget.Answer ask(DataConfig config) {
        return (DataWidget.Answer) eruptWidgetService.data(DATA, json(config));
    }

    private static DataConfig orders(Filter... filters) {
        DataConfig config = new DataConfig();
        config.setErupt(ORDER);
        config.setFilters(List.of(filters));
        return config;
    }

    private static Filter filter(String key, Object value) {
        Filter filter = new Filter();
        filter.setKey(key);
        filter.setValue(value);
        return filter;
    }

    private static Filter days(int days) {
        Filter filter = filter(ORDERED, null);
        filter.setDays(days);
        return filter;
    }

    // the user's role hides or masks fields of the orders
    private void rule(EruptUser user, Map<String, Access> fields) {
        String token = "widget-" + mark + "-" + user.getId();
        fieldPowerHandler.storeRules(Map.of(ORDER, fields.entrySet().stream().collect(Collectors.toMap(Map.Entry::getKey, it -> Map.of(Scene.LIST, it.getValue())))), token, 10);
        MetaContext.registerToken(token);
    }

    private void ordered(Runnable test) {
        List<WidgetModel> orders = transactionTemplate.execute(tx -> {
            eruptDao.lambdaQuery(WidgetModel.class).list().forEach(eruptDao::delete);
            return Stream.of(order("ann", 10, "open", 0), order("ann", 20, "closed", 1), order("ben", 40, "open", 9)).toList();
        });
        try {
            test.run();
        } finally {
            transactionTemplate.executeWithoutResult(tx -> orders.forEach(it -> eruptDao.delete(eruptDao.getEntityManager().merge(it))));
        }
    }

    private WidgetModel order(String buyer, int amount, String stage, int daysAgo) {
        WidgetModel it = new WidgetModel();
        it.setBuyer(buyer);
        it.setAmount(amount);
        it.setStage(stage);
        it.setPaid(true);
        it.setOrdered(Timestamp.valueOf(LocalDate.now().minusDays(daysAgo).atTime(12, 0)));
        eruptDao.persist(it);
        return it;
    }

    // a session of the user holding the menu of a workbench
    private void board(EruptUser user, String code, String... menus) {
        board(null, user, code, menus);
    }

    private void board(String tenant, EruptUser user, String code, String... menus) {
        as(tenant, user);
        EruptMenu menu = new EruptMenu();
        menu.setType(EruptBoard.MENU_TYPE);
        Map<String, Object> held = new HashMap<>(Map.of(code.toLowerCase(), menu));
        for (String it : menus) held.put(it.toLowerCase(), new EruptMenu());
        eruptSessionService.putMap(SessionKey.MENU_VALUE_MAP + "widget-" + mark + "-" + user.getId(), held, 10, TimeUnit.MINUTES);
    }

    private List<String> codes() {
        return eruptWidgetService.list().stream().map(WidgetVo::code).toList();
    }

    private EruptUser user(String name) {
        return transactionTemplate.execute(tx -> {
            EruptUser user = new EruptUser();
            user.setAccount(name + "-" + mark);
            user.setName(name);
            user.setIsAdmin(false);
            user.setStatus(true);
            eruptDao.persist(user);
            created.add(user);
            return user;
        });
    }

    // a session of the user holding the given menus
    private void as(EruptUser user, String... menus) {
        as(null, user, menus);
    }

    private void as(String tenant, EruptUser user, String... menus) {
        String token = "widget-" + mark + "-" + user.getId();
        MetaUserinfo info = new MetaUserinfo();
        info.setId(user.getId());
        info.setAccount(user.getAccount());
        info.setUsername(user.getName());
        info.setSuperAdmin(List.of(menus).contains(SUPER));
        eruptSessionService.put(SessionKey.USER_INFO + token, GsonFactory.getGson().toJson(info), 10, TimeUnit.MINUTES);
        Map<String, Object> menuMap = new HashMap<>();
        for (String menu : menus) menuMap.put(menu.toLowerCase(), new EruptMenu());
        if (!menuMap.isEmpty()) eruptSessionService.putMap(SessionKey.MENU_VALUE_MAP + token, menuMap, 10, TimeUnit.MINUTES);
        MetaContext.remove();
        MetaContext.register(new MetaUser(user.getId(), user.getAccount(), user.getName(), tenant));
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader(EruptReqHeaderConst.ERUPT_HEADER_TOKEN, token);
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
    }

}
