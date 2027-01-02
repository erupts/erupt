package xyz.erupt.upms.controller;

import com.google.gson.JsonObject;
import jakarta.annotation.Resource;
import org.springframework.web.bind.annotation.*;
import xyz.erupt.core.annotation.EruptRouter;
import xyz.erupt.core.constant.EruptRestPath;
import xyz.erupt.core.exception.EruptApiErrorTip;
import xyz.erupt.core.exception.EruptWebApiRuntimeException;
import xyz.erupt.core.view.R;
import xyz.erupt.upms.service.EruptBoardService;
import xyz.erupt.upms.service.EruptWidgetService;
import xyz.erupt.upms.vo.BoardVo;
import xyz.erupt.upms.vo.WidgetTile;
import xyz.erupt.upms.vo.WidgetVo;
import xyz.erupt.upms.widget.DataWidget;

import java.util.List;

/**
 * Home widgets
 *
 * @order 17
 * @apiNote The widgets modules offer, and the boards they are placed on: the home page and the workbenches.
 * Every route needs a login; a widget bound to a menu is listed and answered only to users holding that menu,
 * save for the tiles the super administrator put on the home page.
 *
 * @author YuePeng
 * date 2026/12/30
 */
@RestController
@RequestMapping(EruptRestPath.ERUPT_API + "/widget")
public class EruptWidgetController {

    @Resource
    private EruptWidgetService eruptWidgetService;

    @Resource
    private EruptBoardService eruptBoardService;

    @Resource
    private DataWidget dataWidget;

    /**
     * Widgets the current user may place, and those standing on the home page (given: true).
     */
    @GetMapping
    @EruptRouter(verifyType = EruptRouter.VerifyType.LOGIN)
    public R<List<WidgetVo>> list() {
        return R.ok(eruptBoardService.widgets());
    }

    /**
     * The erupts the current user may make a business data tile of.
     */
    @GetMapping("/tables")
    @EruptRouter(verifyType = EruptRouter.VerifyType.LOGIN)
    public R<List<String>> tables() {
        return R.ok(dataWidget.tables());
    }

    /**
     * Data of one tile, in the shape of its widget's kind.
     *
     * @apiNote A tile that cannot be answered says why in message, with success false: a board shows it in the tile and goes on. Status WARNING: its settings are at fault, asking again is no use.
     * @param code   Widget code
     * @param config What the tile is set up with, saved or not; null for a widget without settings
     * @param tile   Id of a tile of the home page, answered as it was saved there whatever menus the user holds
     */
    @PostMapping("/data/{code}")
    @EruptRouter(verifyType = EruptRouter.VerifyType.LOGIN)
    public R<Object> data(@PathVariable("code") String code, @RequestBody(required = false) JsonObject config, @RequestParam(value = "tile", required = false) String tile) {
        try {
            return R.ok(null == tile ? eruptWidgetService.data(code, config) : eruptBoardService.data(code, tile, config));
        } catch (EruptWebApiRuntimeException | EruptApiErrorTip e) {
            R<Object> r = R.errorNotIntercept(e.getMessage(), null);
            if (e instanceof EruptWidgetService.Refused) r.setStatus(R.Status.WARNING);
            return r;
        }
    }

    /**
     * The boards the current user may open, laid out as {@link #board} answers.
     */
    @GetMapping("/boards")
    @EruptRouter(verifyType = EruptRouter.VerifyType.LOGIN)
    public R<List<BoardVo>> boards() {
        return R.ok(eruptBoardService.boards());
    }

    /**
     * A board as its page opens it, with the layout everyone is given.
     * Null for a board that is not there, is switched off, or is not the user's to open.
     *
     * @param board "home", or the code of a workbench
     */
    @GetMapping("/board/{board}")
    @EruptRouter(verifyType = EruptRouter.VerifyType.LOGIN)
    public R<BoardVo> board(@PathVariable("board") String board) {
        return R.ok(eruptBoardService.board(board));
    }

    /**
     * Set the layout of a board, the same for everyone: of the home page for the super administrator, of a workbench
     * for who may edit the workbenches. A null body takes it away.
     */
    @PutMapping("/board/{board}")
    @EruptRouter(verifyType = EruptRouter.VerifyType.LOGIN)
    public R<Void> save(@PathVariable("board") String board, @RequestBody(required = false) BoardVo.Layout layout) {
        eruptBoardService.save(board, layout);
        return R.ok();
    }

}
