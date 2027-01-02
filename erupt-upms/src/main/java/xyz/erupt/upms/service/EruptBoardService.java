package xyz.erupt.upms.service;

import com.google.gson.Gson;
import com.google.gson.JsonObject;
import com.google.gson.reflect.TypeToken;
import jakarta.annotation.Resource;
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
import xyz.erupt.upms.model.EruptBoard;
import xyz.erupt.upms.model.EruptBoardLayout;
import xyz.erupt.upms.model.EruptMenu;
import xyz.erupt.upms.vo.BoardVo;
import xyz.erupt.upms.vo.WidgetTile;
import xyz.erupt.upms.vo.WidgetVo;

import java.nio.charset.StandardCharsets;
import java.util.*;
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

    // null: no such board, switched off, or not the user's to open. One answer for the three, a code is not to be probed
    public BoardVo board(String code) {
        EruptBoard board = this.opened(code);
        return null == board ? null : this.vo(code, board);
    }

    // every board the user may open, the home page first
    public List<BoardVo> boards() {
        return Stream.concat(Stream.of(this.board(EruptBoard.HOME)), eruptDao.lambdaQuery(EruptBoard.class).eq(EruptBoard::getStatus, true).orderBy(EruptBoard::getName).list().stream()
                .filter(it -> this.opens(it.getCode())).map(it -> this.vo(it.getCode(), it))).toList();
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
        return Stream.ofNullable(this.shared(EruptBoard.HOME, widgets)).flatMap(List::stream);
    }

    private BoardVo vo(String code, EruptBoard board) {
        Map<String, EruptWidget<?>> widgets = eruptWidgetService.known();
        EruptBoardLayout layout = this.layout(code);
        List<WidgetTile> tiles = this.shared(code, widgets), sees = this.seen(code, tiles, widgets);
        boolean keeper = this.keeper(code);
        // what a module brings closes up for a reader too; its keeper sees it as everyone would be given it
        if (!keeper && null != sees && null == layout) spread(sees);
        return new BoardVo(code, said(board.getName()), null == sees ? null : new BoardVo.Layout(sees, Optional.ofNullable(layout).map(EruptBoardLayout::getRefresh).orElse(USUAL)), keeper,
                null != layout, file(code).exists(), null != tiles && !tiles.isEmpty() && sees.isEmpty());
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
     * @param laid the layout, null to drop it: the home page goes back to the welcome page, a module's workbench to
     *             what the module brings, any other to none
     */
    @Transactional
    public void save(String code, BoardVo.Layout laid) {
        Erupts.powerLegal(this.keeper(code));
        if (null == this.opened(code)) throw new EruptWebApiRuntimeException(I18nTranslate.$translate("upms.board_unknown"));
        EruptBoardLayout layout = this.layout(code);
        if (null == laid) {
            if (null != layout) eruptDao.delete(layout);
            return;
        }
        if (null == laid.tiles() || !REFRESH.contains(laid.refresh())) throw illegal();
        String json = gson.toJson(this.kept(code, laid.tiles()));
        if (json.getBytes(StandardCharsets.UTF_8).length > MAX_CONFIG) throw illegal();
        if (null == layout) {
            layout = new EruptBoardLayout();
            layout.setBoard(code);
            eruptDao.persist(layout);
        }
        layout.setConfig(json);
        layout.setRefresh(laid.refresh());
        layout.setUpdateTime(new Date());
    }

    // The layout as it is to be stored: what the page sends holds only what its user was sent. What was kept from
    // them was not theirs to change or take out, and stays as it was for those who may see it
    private List<WidgetTile> kept(String code, List<WidgetTile> tiles) {
        Map<String, EruptWidget<?>> widgets = eruptWidgetService.known();
        List<WidgetTile> shared = Optional.ofNullable(this.shared(code, widgets)).orElse(List.of());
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

    // The home page is everyone's and has no definition, so it is answered with one made up for it. A workbench
    // is open while it is switched on, to whoever holds a menu of it, and to who looks after the workbenches:
    // they arrange it before it has a menu
    private EruptBoard opened(String code) {
        if (EruptBoard.HOME.equals(code)) return new EruptBoard();
        EruptBoard board = eruptDao.lambdaQuery(EruptBoard.class).eq(EruptBoard::getCode, code).eq(EruptBoard::getStatus, true).one();
        return null != board && this.opens(code) ? board : null;
    }

    private boolean opens(String code) {
        EruptMenu menu = eruptUserService.getEruptMenuByValue(code);
        return this.keeper(code) || null != menu && EruptBoard.MENU_TYPE.equals(menu.getType());
    }

    // who may edit a workbench looks after them all; the home page shows everyone what is on it, menu or none
    private boolean keeper(String code) {
        return EruptBoard.HOME.equals(code) ? eruptUserService.getSimpleUserInfo().isSuperAdmin() : null != eruptUserService.getEruptMenuByValue(EruptBoard.EDIT_PERMISSION);
    }

    private List<WidgetTile> tiles(String code) {
        EruptBoardLayout layout = this.layout(code);
        return null == layout ? null : gson.fromJson(layout.getConfig(), TILES);
    }

    // what a board's users start from: as its keeper left it, or as the module that brings it lays it out
    private List<WidgetTile> shared(String code, Map<String, EruptWidget<?>> widgets) {
        List<WidgetTile> kept = this.tiles(code);
        return null == kept ? this.brought(code, widgets) : kept;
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

    private EruptBoardLayout layout(String code) {
        return eruptDao.lambdaQuery(EruptBoardLayout.class).eq(EruptBoardLayout::getBoard, code).one();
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

    // a workbench defined later under the same code must not come up in the layouts of this one
    @Override
    public void afterDelete(EruptBoard board) {
        eruptDao.lambdaQuery(EruptBoardLayout.class).eq(EruptBoardLayout::getBoard, board.getCode()).list().forEach(eruptDao::delete);
    }

}
