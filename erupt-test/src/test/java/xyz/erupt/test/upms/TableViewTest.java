package xyz.erupt.test.upms;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import jakarta.annotation.Resource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import xyz.erupt.annotation.Vis;
import xyz.erupt.core.config.GsonFactory;
import xyz.erupt.core.service.EruptCoreService;
import xyz.erupt.core.service.EruptVisService;
import xyz.erupt.core.view.EruptModel;
import xyz.erupt.core.context.MetaContext;
import xyz.erupt.core.context.MetaUser;
import xyz.erupt.core.exception.EruptWebApiRuntimeException;
import xyz.erupt.core.module.MetaUserinfo;
import xyz.erupt.test.EruptApplicationTests;
import xyz.erupt.test.model.erupt.ViewLayoutModel;
import xyz.erupt.upms.constant.EruptReqHeaderConst;
import xyz.erupt.upms.constant.SessionKey;
import xyz.erupt.upms.model.EruptTableView;
import xyz.erupt.upms.model.EruptUser;
import xyz.erupt.upms.service.EruptSessionService;
import xyz.erupt.upms.service.EruptTableViewService;
import xyz.erupt.upms.vo.TableViewInput;
import xyz.erupt.upms.vo.TableViewVo;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Saved table views: a private view is its creator's alone, a shared one is listed to everyone and
 * stays its creator's (or a super admin's) to change.
 */
class TableViewTest extends EruptApplicationTests {

    @Resource
    private EruptTableViewService eruptTableViewService;

    @Resource
    private EruptSessionService eruptSessionService;

    @Resource
    private TransactionTemplate transactionTemplate;

    @Resource
    private EruptVisService eruptVisService;

    private final String mark = UUID.randomUUID().toString().substring(0, 8);

    // a model name of this run alone, so views of other runs never show
    private final String erupt = "ViewLayoutModel" + mark;

    private final List<EruptUser> created = new ArrayList<>();

    // views saved on the real model, which carry a layout
    private final List<Long> laid = new ArrayList<>();

    private EruptUser alice, bob, admin;

    @BeforeEach
    void setUp() {
        alice = user("alice", false);
        bob = user("bob", false);
        admin = user("admin", true);
    }

    @AfterEach
    void cleanUp() {
        MetaContext.remove();
        RequestContextHolder.resetRequestAttributes();
        transactionTemplate.executeWithoutResult(tx -> {
            eruptDao.lambdaQuery(EruptTableView.class).eq(EruptTableView::getErupt, erupt).list().forEach(eruptDao::delete);
            eruptDao.lambdaQuery(EruptTableView.class).in(EruptTableView::getId, laid.isEmpty() ? List.of(-1L) : laid).list().forEach(eruptDao::delete);
            created.forEach(it -> eruptDao.delete(eruptDao.getEntityManager().merge(it)));
        });
    }

    @Test
    void privateViewsAreTheirCreatorsAlone() {
        as(alice);
        TableViewVo mine = eruptTableViewService.add(erupt, input("Mine", false));
        assertTrue(mine.isMine());
        assertTrue(mine.isEditable());
        assertEquals("{\"sort\":[]}", mine.getConfig().toString());
        as(bob);
        assertTrue(eruptTableViewService.list(erupt).isEmpty(), "another user's private view is not listed");
        assertThrows(EruptWebApiRuntimeException.class, () -> eruptTableViewService.update(erupt, mine.getId(), input("Taken", false)));
        assertThrows(EruptWebApiRuntimeException.class, () -> eruptTableViewService.delete(erupt, mine.getId()));
    }

    @Test
    void sharedViewsAreListedToAllAndChangedByTheirCreator() {
        as(alice);
        TableViewVo shared = eruptTableViewService.add(erupt, input("Team", true));
        as(bob);
        TableViewVo own = eruptTableViewService.add(erupt, input("Bob", false));
        List<TableViewVo> list = eruptTableViewService.list(erupt);
        assertEquals(List.of(shared.getId(), own.getId()), list.stream().map(TableViewVo::getId).toList(), "shared first");
        assertFalse(list.get(0).isEditable());
        assertEquals("alice", list.get(0).getOwner());
        assertThrows(EruptWebApiRuntimeException.class, () -> eruptTableViewService.update(erupt, shared.getId(), input("Hijack", true)));
        as(admin);
        assertEquals("Renamed", eruptTableViewService.update(erupt, shared.getId(), input("Renamed", true)).getName());
        as(alice);
        eruptTableViewService.delete(erupt, shared.getId());
        assertTrue(eruptTableViewService.list(erupt).isEmpty());
    }

    @Test
    void aViewBelongsToItsModel() {
        as(alice);
        TableViewVo view = eruptTableViewService.add(erupt, input("Mine", false));
        assertThrows(EruptWebApiRuntimeException.class, () -> eruptTableViewService.update(erupt + "x", view.getId(), input("Moved", false)));
    }

    @Test
    void inputIsChecked() {
        as(alice);
        assertThrows(EruptWebApiRuntimeException.class, () -> eruptTableViewService.add(erupt, input(" ", false)));
        assertThrows(EruptWebApiRuntimeException.class, () -> eruptTableViewService.add(erupt, input("x".repeat(65), false)));
        TableViewInput notObject = input("Array", false);
        notObject.setConfig(JsonParser.parseString("[1]"));
        assertThrows(EruptWebApiRuntimeException.class, () -> eruptTableViewService.add(erupt, notObject));
        TableViewInput huge = input("Huge", false);
        JsonObject big = new JsonObject();
        big.addProperty("x", "y".repeat(70 * 1024));
        huge.setConfig(big);
        assertThrows(EruptWebApiRuntimeException.class, () -> eruptTableViewService.add(erupt, huge));
    }

    @Test
    void aLayoutIsFoundByTheWritesOfThoseWhoCanOpenIt() {
        String model = ViewLayoutModel.class.getSimpleName();
        EruptModel eruptModel = EruptCoreService.getErupt(model);
        as(alice);
        TableViewInput board = input("Board", false);
        board.setConfig(JsonParser.parseString("{\"layout\":{\"type\":\"BOARD\",\"boardView\":{\"groupField\":\"status\",\"wipLimit\":3}}}"));
        TableViewVo view = eruptTableViewService.add(model, board);
        laid.add(view.getId());
        String code = EruptTableViewService.VIS_PREFIX + view.getId();
        Vis vis = eruptVisService.find(eruptModel, code).orElseThrow();
        assertEquals(Vis.Type.BOARD, vis.type());
        assertEquals("status", vis.boardView().groupField());
        assertEquals(3, vis.boardView().wipLimit());
        assertEquals(code, vis.code());
        as(bob);
        assertTrue(eruptVisService.find(eruptModel, code).isEmpty(), "another user's private layout is not found");
        assertTrue(eruptVisService.find(eruptModel, EruptTableViewService.VIS_PREFIX + "x").isEmpty());
    }

    @Test
    void anIllegalLayoutIsNotSaved() {
        String model = ViewLayoutModel.class.getSimpleName();
        as(alice);
        TableViewInput unreadable = input("Secret", false);
        unreadable.setConfig(JsonParser.parseString("{\"layout\":{\"type\":\"BOARD\",\"boardView\":{\"groupField\":\"secret\"}}}"));
        assertThrows(EruptWebApiRuntimeException.class, () -> eruptTableViewService.add(model, unreadable));
        TableViewInput cloud = input("Cloud", false);
        cloud.setConfig(JsonParser.parseString("{\"layout\":{\"type\":\"CARD\"}}"));
        assertThrows(EruptWebApiRuntimeException.class, () -> eruptTableViewService.add("node." + model, cloud));
    }

    // ------------------------------------------------------------------ fixtures

    private static TableViewInput input(String name, boolean shared) {
        TableViewInput input = new TableViewInput();
        input.setName(name);
        input.setShared(shared);
        input.setConfig(JsonParser.parseString("{\"sort\":[]}"));
        return input;
    }

    private EruptUser user(String name, boolean superAdmin) {
        return transactionTemplate.execute(tx -> {
            EruptUser user = new EruptUser();
            user.setAccount(name + "-" + mark);
            user.setName(name);
            user.setIsAdmin(superAdmin);
            user.setStatus(true);
            eruptDao.persist(user);
            created.add(user);
            return user;
        });
    }

    private void as(EruptUser user) {
        String token = "table-view-" + mark + "-" + user.getId();
        MetaUserinfo info = new MetaUserinfo();
        info.setId(user.getId());
        info.setAccount(user.getAccount());
        info.setUsername(user.getName());
        info.setSuperAdmin(Boolean.TRUE.equals(user.getIsAdmin()));
        eruptSessionService.put(SessionKey.USER_INFO + token, GsonFactory.getGson().toJson(info), 10, TimeUnit.MINUTES);
        MetaContext.remove();
        MetaContext.register(new MetaUser(user.getId(), user.getAccount(), user.getName()));
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader(EruptReqHeaderConst.ERUPT_HEADER_TOKEN, token);
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
    }

}
