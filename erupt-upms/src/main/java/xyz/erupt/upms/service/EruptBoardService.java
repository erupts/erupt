package xyz.erupt.upms.service;

import com.google.gson.Gson;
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

import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * The boards of widgets and how they are laid out: the home page everyone has, and the workbenches
 * defined as {@link EruptBoard}. A board has the layout its users start from, set by whoever looks
 * after the workbenches, and under it the layout each user made of it for themselves.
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

    private BoardVo vo(String code, EruptBoard board) {
        Map<String, EruptWidget<?>> widgets = eruptWidgetService.known();
        List<WidgetTile> mine = this.mine(code), shared = this.shared(code, widgets), opened = null == mine ? shared : mine, sees = this.seen(shared, widgets);
        boolean keeper = this.keeper();
        // what a module brings closes up for a reader too; its keeper sees it as everyone would be given it
        if (!keeper && null != sees && null == this.layout(code, EruptBoardLayout.EVERYONE)) spread(sees);
        return new BoardVo(code, said(board.getName()), this.laid(code, eruptUserService.getCurrentUid(), this.seen(mine, widgets)), this.laid(code, EruptBoardLayout.EVERYONE, sees), keeper,
                null != this.layout(code, EruptBoardLayout.EVERYONE), file(code).exists(), null != opened && !opened.isEmpty() && this.seen(opened, widgets).isEmpty());
    }

    private BoardVo.Layout laid(String code, long user, List<WidgetTile> tiles) {
        return null == tiles ? null : new BoardVo.Layout(tiles, Optional.ofNullable(this.layout(code, user)).map(EruptBoardLayout::getRefresh).orElse(USUAL));
    }

    // Without the tiles that are not the user's to see, and those no module offers any more
    private List<WidgetTile> seen(List<WidgetTile> tiles, Map<String, EruptWidget<?>> widgets) {
        return null == tiles ? null : tiles.stream().filter(it -> widgets.containsKey(it.getCode()))
                .map(it -> eruptWidgetService.seen(widgets.get(it.getCode()), it)).filter(Objects::nonNull).peek(it -> it.setTitle(said(it.getTitle()))).toList();
    }

    /**
     * A workbench has one layout, the same for everyone; only of the home page a user may have their own.
     *
     * @param laid     the layout, null to drop it: the user's own goes back to the one of everyone,
     *                 the one of everyone to none, which on the home page is the welcome page and on a module's workbench what the module brings
     * @param everyone the layout everyone is given, set only by who looks after the workbenches; of a workbench it always is
     */
    @Transactional
    public void save(String code, BoardVo.Layout laid, boolean everyone) {
        everyone |= !EruptBoard.HOME.equals(code);
        if (everyone) Erupts.powerLegal(this.keeper());
        if (null == this.opened(code)) throw new EruptWebApiRuntimeException(I18nTranslate.$translate("upms.board_unknown"));
        long user = everyone ? EruptBoardLayout.EVERYONE : eruptUserService.getCurrentUid();
        EruptBoardLayout layout = this.layout(code, user);
        if (null == laid) {
            if (null != layout) eruptDao.delete(layout);
            return;
        }
        if (null == laid.tiles() || !REFRESH.contains(laid.refresh())) throw illegal();
        String json = gson.toJson(this.kept(code, laid.tiles(), everyone));
        if (json.getBytes(StandardCharsets.UTF_8).length > MAX_CONFIG) throw illegal();
        if (null == layout) {
            layout = new EruptBoardLayout();
            layout.setBoard(code);
            layout.setUserId(user);
            eruptDao.persist(layout);
        }
        layout.setConfig(json);
        layout.setRefresh(laid.refresh());
        layout.setUpdateTime(new Date());
    }

    // The layout as it is to be stored: what the page sends holds only what its user was sent. What was kept from
    // them was not theirs to change or take out, and stays as it was for those who may see it
    private List<WidgetTile> kept(String code, List<WidgetTile> tiles, boolean everyone) {
        Map<String, EruptWidget<?>> widgets = eruptWidgetService.known();
        List<WidgetTile> mine = this.mine(code), shared = this.shared(code, widgets);
        // a tile stands in both layouts under one id; the page showed the user's own if there is one
        Map<String, WidgetTile> before = new HashMap<>();
        Stream.of(shared, mine).filter(Objects::nonNull).flatMap(List::stream).forEach(it -> before.put(it.getId(), it));
        List<WidgetTile> kept = new ArrayList<>();
        Set<String> ids = new HashSet<>();
        for (WidgetTile tile : tiles) {
            if (null == tile || StringUtils.isBlank(tile.getId()) || !ids.add(tile.getId())) throw illegal();
            EruptWidget<?> widget = widgets.get(tile.getCode());
            if (null == widget) continue;
            WidgetTile old = before.get(tile.getId());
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
        Optional.ofNullable(everyone || null == mine ? shared : mine).ifPresent(it -> it.stream().filter(tile -> widgets.containsKey(tile.getCode())
                && null == eruptWidgetService.seen(widgets.get(tile.getCode()), tile) && ids.add(tile.getId())).forEach(kept::add));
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
        return this.keeper() || null != menu && EruptBoard.MENU_TYPE.equals(menu.getType());
    }

    // who may edit a workbench looks after them all, the home page everyone starts from included
    private boolean keeper() {
        return null != eruptUserService.getEruptMenuByValue(EruptBoard.EDIT_PERMISSION);
    }

    private List<WidgetTile> mine(String code) {
        return EruptBoard.HOME.equals(code) ? this.tiles(code, eruptUserService.getCurrentUid()) : null;
    }

    private List<WidgetTile> tiles(String code, long user) {
        EruptBoardLayout layout = this.layout(code, user);
        return null == layout ? null : gson.fromJson(layout.getConfig(), TILES);
    }

    // what a board's users start from: as its keeper left it, or as the module that brings it lays it out
    private List<WidgetTile> shared(String code, Map<String, EruptWidget<?>> widgets) {
        List<WidgetTile> kept = this.tiles(code, EruptBoardLayout.EVERYONE);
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

    private EruptBoardLayout layout(String code, long user) {
        return eruptDao.lambdaQuery(EruptBoardLayout.class).eq(EruptBoardLayout::getBoard, code).eq(EruptBoardLayout::getUserId, user).one();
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
