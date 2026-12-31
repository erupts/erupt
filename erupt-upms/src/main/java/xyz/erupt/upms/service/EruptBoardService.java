package xyz.erupt.upms.service;

import com.google.gson.Gson;
import com.google.gson.reflect.TypeToken;
import jakarta.annotation.Resource;
import org.apache.commons.lang3.StringUtils;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import xyz.erupt.annotation.fun.DataProxy;
import xyz.erupt.core.config.GsonFactory;
import xyz.erupt.core.exception.EruptWebApiRuntimeException;
import xyz.erupt.core.i18n.I18nTranslate;
import xyz.erupt.core.util.Erupts;
import xyz.erupt.core.widget.EruptWidget;
import xyz.erupt.jpa.dao.EruptDao;
import xyz.erupt.upms.model.EruptBoard;
import xyz.erupt.upms.model.EruptBoardLayout;
import xyz.erupt.upms.model.EruptMenu;
import xyz.erupt.upms.vo.BoardVo;
import xyz.erupt.upms.vo.WidgetTile;

import java.nio.charset.StandardCharsets;
import java.util.*;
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

    // seconds between reloads a tile may be given
    private static final Set<Integer> REFRESH = Set.of(0, 30, 60, 300);

    // a layout is places and settings, not data: a few kilobytes at most
    static final int MAX_CONFIG = 64 * 1024;

    private final Gson gson = GsonFactory.getGson();

    @Resource
    private EruptDao eruptDao;

    @Resource
    private EruptUserService eruptUserService;

    @Resource
    private EruptWidgetService eruptWidgetService;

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
        List<WidgetTile> mine = this.tiles(code, eruptUserService.getCurrentUid()), shared = this.tiles(code, EruptBoardLayout.EVERYONE), opened = null == mine ? shared : mine;
        Map<String, EruptWidget<?>> widgets = eruptWidgetService.known();
        return new BoardVo(code, board.getName(), this.seen(mine, widgets), this.seen(shared, widgets), this.keeper(),
                null != opened && !opened.isEmpty() && this.seen(opened, widgets).isEmpty());
    }

    // Without the tiles that are not the user's to see, and those no module offers any more
    private List<WidgetTile> seen(List<WidgetTile> tiles, Map<String, EruptWidget<?>> widgets) {
        return null == tiles ? null : tiles.stream().filter(it -> widgets.containsKey(it.getCode()))
                .map(it -> eruptWidgetService.seen(widgets.get(it.getCode()), it)).filter(Objects::nonNull).toList();
    }

    /**
     * @param tiles    the layout, null to drop it: the user's own goes back to the one of everyone,
     *                 the one of everyone to none, which on the home page is the welcome page
     * @param everyone the layout the board's users start from, set only by who looks after the workbenches
     */
    @Transactional
    public void save(String code, List<WidgetTile> tiles, boolean everyone) {
        if (everyone) Erupts.powerLegal(this.keeper());
        if (null == this.opened(code)) throw new EruptWebApiRuntimeException(I18nTranslate.$translate("upms.board_unknown"));
        long user = everyone ? EruptBoardLayout.EVERYONE : eruptUserService.getCurrentUid();
        EruptBoardLayout layout = this.layout(code, user);
        if (null == tiles) {
            if (null != layout) eruptDao.delete(layout);
            return;
        }
        String json = gson.toJson(this.kept(code, tiles, everyone));
        if (json.getBytes(StandardCharsets.UTF_8).length > MAX_CONFIG) throw illegal();
        if (null == layout) {
            layout = new EruptBoardLayout();
            layout.setBoard(code);
            layout.setUserId(user);
            eruptDao.persist(layout);
        }
        layout.setConfig(json);
        layout.setUpdateTime(new Date());
    }

    // The layout as it is to be stored: what the page sends holds only what its user was sent. What was kept from
    // them was not theirs to change or take out, and stays as it was for those who may see it
    private List<WidgetTile> kept(String code, List<WidgetTile> tiles, boolean everyone) {
        List<WidgetTile> mine = this.tiles(code, eruptUserService.getCurrentUid()), shared = this.tiles(code, EruptBoardLayout.EVERYONE);
        // a tile stands in both layouts under one id; the page showed the user's own if there is one
        Map<String, WidgetTile> before = new HashMap<>();
        Stream.of(shared, mine).filter(Objects::nonNull).flatMap(List::stream).forEach(it -> before.put(it.getId(), it));
        Map<String, EruptWidget<?>> widgets = eruptWidgetService.known();
        List<WidgetTile> kept = new ArrayList<>();
        Set<String> ids = new HashSet<>();
        for (WidgetTile tile : tiles) {
            if (null == tile || StringUtils.isBlank(tile.getId()) || !ids.add(tile.getId()) || null != tile.getRefresh() && !REFRESH.contains(tile.getRefresh())) throw illegal();
            EruptWidget<?> widget = widgets.get(tile.getCode());
            if (null == widget) continue;
            WidgetTile old = before.get(tile.getId());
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

    // who may open the workbench list looks after the workbenches, the layout everyone starts from included
    private boolean keeper() {
        return null != eruptUserService.getEruptMenuByValue(EruptBoard.class.getSimpleName());
    }

    private List<WidgetTile> tiles(String code, long user) {
        EruptBoardLayout layout = this.layout(code, user);
        return null == layout ? null : gson.fromJson(layout.getConfig(), new TypeToken<List<WidgetTile>>() {
        }.getType());
    }

    private EruptBoardLayout layout(String code, long user) {
        return eruptDao.lambdaQuery(EruptBoardLayout.class).eq(EruptBoardLayout::getBoard, code).eq(EruptBoardLayout::getUserId, user).one();
    }

    // ---------- the workbench list ----------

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
