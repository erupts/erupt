package xyz.erupt.upms.service;

import com.google.gson.Gson;
import com.google.gson.JsonObject;
import com.google.gson.reflect.TypeToken;
import jakarta.annotation.Resource;
import jakarta.persistence.EntityManager;
import lombok.SneakyThrows;
import org.apache.commons.lang3.StringUtils;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import xyz.erupt.annotation.fun.DataProxy;
import xyz.erupt.core.config.GsonFactory;
import xyz.erupt.core.exception.EruptWebApiRuntimeException;
import xyz.erupt.core.i18n.I18nTranslate;
import xyz.erupt.core.module.EruptModuleInvoke;
import xyz.erupt.core.util.Erupts;
import xyz.erupt.core.widget.EruptWidget;
import xyz.erupt.jpa.dao.EruptDao;
import xyz.erupt.linq.lambda.LambdaSee;
import xyz.erupt.upms.helper.UpmsTenant;
import xyz.erupt.upms.model.EruptBoard;
import xyz.erupt.upms.model.EruptMenu;
import xyz.erupt.upms.tenant.UpmsTenantIdentifierResolver;
import xyz.erupt.upms.tenant.UpmsTenantSessions;
import xyz.erupt.upms.vo.BoardVo;
import xyz.erupt.upms.vo.WidgetTile;
import xyz.erupt.upms.vo.WidgetVo;

import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * The boards of widgets and how they are laid out: the home page everyone has, and the workbenches
 * defined as {@link EruptBoard}. A board has one layout, the same for everyone: of the home page the
 * super administrator's to set, of a workbench that of whoever looks after the workbenches.
 *
 * @author YuePeng
 * date 2026/12/30
 */
@Service
public class EruptBoardService implements DataProxy<EruptBoard> {

    // seconds between reloads of a page, 0 for none, and those of one nobody chose them for
    private static final Set<Integer> REFRESH = Set.of(0, 30, 60, 300);

    private static final int USUAL = 300;

    // a layout is places and settings, not data: a few kilobytes at most
    static final int MAX_CONFIG = 64 * 1024;

    private static final int COLUMNS = 24;

    private static final TypeToken<List<WidgetTile>> TILES = new TypeToken<>() {
    };

    private final Gson gson = GsonFactory.getGson();

    @Resource
    private EruptDao eruptDao;

    @Resource
    private EruptUserService eruptUserService;

    @Resource
    private EruptWidgetService eruptWidgetService;

    @Resource
    private EruptModuleStore eruptModuleStore;

    @Resource
    private UpmsTenantSessions tenantSessions;

    @Resource
    private UpmsTenantIdentifierResolver tenantResolver;

    // null: no such board, switched off, or not the user's to open. One answer for the three, a code is not to be probed
    public BoardVo board(String code) {
        EruptBoard board = this.opened(code);
        return null == board ? null : this.vo(board);
    }

    // every board the user may open, the home page first
    public List<BoardVo> boards() {
        Map<String, EruptBoard> boards = new HashMap<>();
        this.platform(em -> eruptDao.lambdaQuery(em, EruptBoard.class).list()).forEach(it -> boards.put(it.getCode(), it));
        eruptDao.lambdaQuery(EruptBoard.class).list().forEach(it -> boards.put(it.getCode(), it));
        boards.remove(EruptBoard.HOME);
        return Stream.concat(Stream.of(this.board(EruptBoard.HOME)), boards.values().stream().filter(this::opens)
                .sorted(Comparator.comparing(EruptBoard::getName)).map(this::vo)).toList();
    }

    // the widgets the user may place, and what it takes to draw the home page
    public List<WidgetVo> widgets() {
        return eruptWidgetService.list(this.home(eruptWidgetService.known()).map(WidgetTile::getCode).collect(Collectors.toSet()));
    }

    /**
     * Data of a tile of the home page, by its id: taken off the page, it is nobody's to ask for this way.
     */
    public Object data(String code, String tile, JsonObject asked) {
        Map<String, EruptWidget<?>> widgets = eruptWidgetService.known();
        EruptWidget<?> widget = widgets.get(code);
        WidgetTile given = this.home(widgets).filter(it -> it.getId().equals(tile) && it.getCode().equals(code)).findFirst().orElse(null);
        if (null == widget || null == given) throw EruptWidgetService.unknown();
        return eruptWidgetService.given(widget, given, asked);
    }

    private Stream<WidgetTile> home(Map<String, EruptWidget<?>> widgets) {
        return Stream.ofNullable(this.shared(this.opened(EruptBoard.HOME), widgets)).flatMap(List::stream);
    }

    private BoardVo vo(EruptBoard board) {
        Map<String, EruptWidget<?>> widgets = eruptWidgetService.known();
        String code = board.getCode();
        List<WidgetTile> tiles = this.shared(board, widgets), sees = this.seen(code, tiles, widgets);
        boolean keeper = this.keeper(code);
        // what a module brings closes up for a reader too; its keeper sees it as everyone would be given it
        if (!keeper && null != sees && null == board.getConfig()) spread(sees);
        return new BoardVo(code, said(board.getName()), null == sees ? null : new BoardVo.Layout(sees, Optional.ofNullable(board.getRefresh()).orElse(USUAL)), keeper,
                this.own(board) && null != board.getConfig(), file(code).exists() || this.standsIn(board), null != tiles && !tiles.isEmpty() && sees.isEmpty());
    }

    // Without the tiles that are not the user's to see, and those no module offers any more
    private List<WidgetTile> seen(String code, List<WidgetTile> tiles, Map<String, EruptWidget<?>> widgets) {
        return null == tiles ? null : tiles.stream().filter(it -> widgets.containsKey(it.getCode()))
                .map(it -> this.seen(code, it, widgets.get(it.getCode()))).filter(Objects::nonNull).peek(it -> it.setTitle(said(it.getTitle()))).toList();
    }

    // the home page is everyone's whatever menus they hold, a workbench has a menu of its own
    private WidgetTile seen(String code, WidgetTile tile, EruptWidget<?> widget) {
        WidgetTile seen = eruptWidgetService.seen(widget, tile);
        return null == seen && EruptBoard.HOME.equals(code) ? eruptWidgetService.given(widget, tile) : seen;
    }

    /**
     * Sets the layout of a board, which is everyone's.
     *
     * @param laid the layout, null to drop it: the home page goes back to the welcome page, a tenant's workbench to the
     *             platform's, a module's to what the module brings, any other to none
     */
    @Transactional
    public void save(String code, BoardVo.Layout laid) {
        Erupts.powerLegal(this.keeper(code));
        EruptBoard board = this.opened(code);
        if (null == board) throw new EruptWebApiRuntimeException(I18nTranslate.$translate("upms.board_unknown"));
        if (null == laid) {
            if (this.standsIn(board)) eruptDao.delete(board);
            else if (this.own(board)) this.lay(board, null, null);
            return;
        }
        if (null == laid.tiles() || !REFRESH.contains(laid.refresh())) throw illegal();
        String json = gson.toJson(this.kept(board, laid.tiles()));
        if (json.getBytes(StandardCharsets.UTF_8).length > MAX_CONFIG) throw illegal();
        EruptBoard own = this.own(board) ? board : this.copy(board);
        this.lay(own, json, laid.refresh());
        if (null == own.getId()) eruptDao.persist(own);
    }

    // the platform's is not a tenant's to change: from here on it has its own
    private EruptBoard copy(EruptBoard board) {
        EruptBoard copy = new EruptBoard();
        copy.setCode(board.getCode());
        copy.setName(board.getName());
        copy.setRemark(board.getRemark());
        return copy;
    }

    private void lay(EruptBoard board, String config, Integer refresh) {
        board.setConfig(config);
        board.setRefresh(refresh);
    }

    // The layout as it is to be stored: what the page sends holds only what its user was sent. What was kept from
    // them was not theirs to change or take out, and stays as it was for those who may see it
    private List<WidgetTile> kept(EruptBoard board, List<WidgetTile> tiles) {
        String code = board.getCode();
        Map<String, EruptWidget<?>> widgets = eruptWidgetService.known();
        List<WidgetTile> shared = Optional.ofNullable(this.shared(board, widgets)).orElse(List.of());
        Map<String, WidgetTile> before = new HashMap<>();
        shared.forEach(it -> before.put(it.getId(), it));
        List<WidgetTile> kept = new ArrayList<>();
        Set<String> ids = new HashSet<>();
        for (WidgetTile tile : tiles) {
            if (null == tile || StringUtils.isBlank(tile.getId()) || !ids.add(tile.getId())) throw illegal();
            EruptWidget<?> widget = widgets.get(tile.getCode());
            if (null == widget) continue;
            WidgetTile old = before.get(tile.getId());
            tile.setGiven(false);
            // sent in the reader's language, kept in every one
            if (null != old && Objects.equals(tile.getTitle(), said(old.getTitle()))) tile.setTitle(old.getTitle());
            if (null != old && old.getCode().equals(tile.getCode()) && !eruptWidgetService.whole(widget, old)) {
                kept.add(tile.with(old.getConfig()));
                continue;
            }
            eruptWidgetService.settings(widget, tile.getConfig());
            if (null == eruptWidgetService.seen(widget, tile)) throw EruptWidgetService.unknown();
            kept.add(tile);
        }
        shared.stream().filter(it -> widgets.containsKey(it.getCode()) && null == this.seen(code, it, widgets.get(it.getCode())) && ids.add(it.getId())).forEach(kept::add);
        return kept;
    }

    private static EruptWebApiRuntimeException illegal() {
        return new EruptWebApiRuntimeException(I18nTranslate.$translate("Illegal home layout"));
    }

    // The home page is everyone's, arranged or not. A workbench is open while it is switched on
    private EruptBoard opened(String code) {
        EruptBoard board = this.find(code);
        if (EruptBoard.HOME.equals(code)) return null == board ? home() : board;
        return null != board && this.opens(board) ? board : null;
    }

    private static EruptBoard home() {
        EruptBoard home = new EruptBoard();
        home.setCode(EruptBoard.HOME);
        return home;
    }

    // To whoever holds a menu of it, and to who looks after the workbenches: they arrange it before it has a menu.
    // Those of the platform are not a tenant's to look after, it opens what its menus give it
    private boolean opens(EruptBoard board) {
        if (!Boolean.TRUE.equals(board.getStatus())) return false;
        EruptMenu menu = eruptUserService.getEruptMenuByValue(board.getCode());
        return this.own(board) && this.keeper(board.getCode()) || null != menu && EruptBoard.MENU_TYPE.equals(menu.getType());
    }

    // the tenant's own, or the platform's, which is never anyone else's home page
    private EruptBoard find(String code) {
        EruptBoard own = eruptDao.lambdaQuery(EruptBoard.class).eq(EruptBoard::getCode, code).one();
        return null != own || EruptBoard.HOME.equals(code) ? own : this.platform(code);
    }

    private EruptBoard platform(String code) {
        return this.platform(em -> eruptDao.lambdaQuery(em, EruptBoard.class).eq(EruptBoard::getCode, code).one());
    }

    private <T> T platform(Function<EntityManager, T> query) {
        return tenantSessions.callAs(UpmsTenant.PLATFORM, query);
    }

    // one nobody stored yet is its tenant's to store
    private boolean own(EruptBoard board) {
        return null == board.getTenantId() || tenantResolver.resolveCurrentTenantIdentifier().equals(board.getTenantId());
    }

    // a tenant's row in place of one of the platform
    private boolean standsIn(EruptBoard board) {
        return !EruptBoard.HOME.equals(board.getCode()) && !UpmsTenant.isPlatform(board.getTenantId()) && null != this.platform(board.getCode());
    }

    // who may edit a workbench looks after them all; the home page shows everyone what is on it, menu or none
    private boolean keeper(String code) {
        return EruptBoard.HOME.equals(code) ? eruptUserService.getSimpleUserInfo().isSuperAdmin() : null != eruptUserService.getEruptMenuByValue(EruptBoard.EDIT_PERMISSION);
    }

    // what a board's users start from: as its keeper left it, or as the module that brings it lays it out
    private List<WidgetTile> shared(EruptBoard board, Map<String, EruptWidget<?>> widgets) {
        return null == board.getConfig() ? this.brought(board.getCode(), widgets) : gson.fromJson(board.getConfig(), TILES);
    }

    // where a module lays out the workbench it brings
    private static ClassPathResource file(String code) {
        return new ClassPathResource("workbench/" + code + ".json");
    }

    // Without the tiles of modules that are not here
    @SneakyThrows
    private List<WidgetTile> brought(String code, Map<String, EruptWidget<?>> widgets) {
        ClassPathResource file = file(code);
        if (!file.exists()) return null;
        List<WidgetTile> tiles = gson.fromJson(file.getContentAsString(StandardCharsets.UTF_8), TILES);
        for (int i = 0; i < tiles.size(); i++) tiles.get(i).setId(code + i);
        tiles.removeIf(it -> !eruptWidgetService.offers(widgets.get(it.getCode()), it));
        spread(tiles);
        return tiles;
    }

    // the tiles left in a row take the room of those that are gone
    private static void spread(List<WidgetTile> tiles) {
        tiles.stream().collect(Collectors.groupingBy(WidgetTile::getY)).values().forEach(row -> {
            int width = row.stream().mapToInt(WidgetTile::getCols).sum(), at = 0, x = 0;
            for (WidgetTile tile : row) {
                at += tile.getCols();
                tile.setX(x);
                tile.setCols(Math.round((float) at * COLUMNS / width) - x);
                x += tile.getCols();
            }
        });
    }

    // what a module calls its workbench and tiles is a key, what a user wrote is none and stays as it is
    private static String said(String text) {
        return null == text ? null : I18nTranslate.$translate(text);
    }

    // ---------- the workbench list ----------

    /**
     * Lists the workbenches modules bring, each once per database: renamed, switched off or deleted since, it stays so.
     */
    @Transactional
    public void seed() {
        EruptModuleInvoke.invoke(module -> Stream.ofNullable(module.initMenus()).flatMap(List::stream).filter(it -> EruptBoard.MENU_TYPE.equals(it.getType()))
                .forEach(it -> eruptModuleStore.once(it.getCode(), () -> {
                    EruptBoard board = new EruptBoard();
                    board.setCode(it.getValue());
                    board.setName(it.getName());
                    eruptDao.persist(board);
                })));
    }

    @Override
    public void afterFetch(Collection<Map<String, Object>> list) {
        list.forEach(it -> it.computeIfPresent(LambdaSee.field(EruptBoard::getName), (key, name) -> said(name.toString())));
    }

    @Override
    public void beforeAdd(EruptBoard board) {
        board.setCode(Erupts.generateCode());
    }

}
