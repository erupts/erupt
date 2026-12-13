package xyz.erupt.upms.controller;

import jakarta.annotation.Resource;
import org.springframework.web.bind.annotation.*;
import xyz.erupt.core.annotation.EruptRouter;
import xyz.erupt.core.constant.EruptRestPath;
import xyz.erupt.core.view.R;
import xyz.erupt.upms.service.EruptTableViewService;
import xyz.erupt.upms.vo.TableViewInput;
import xyz.erupt.upms.vo.TableViewVo;

import java.util.List;

/**
 * Saved views
 *
 * @order 16
 * @apiNote The views users save over the table of a model.
 * Every route carries the model name at path index 1, so the erupt permission check applies: whoever may open the model may list its shared views and keep views of their own. cloudProxy = false keeps these routes on the server for a model of an erupt-cloud node: the views and their creators live in the server's database, keyed by "nodeName.eruptName".
 *
 * @author YuePeng
 * date 2026/12/04
 */
@RestController
@RequestMapping(EruptRestPath.ERUPT_API + "/table-view")
public class EruptTableViewController {

    @Resource
    private EruptTableViewService eruptTableViewService;

    /**
     * Saved views of a model: the shared ones, then the current user's private ones.
     *
     * @param erupt Model name
     */
    @GetMapping("/{erupt}")
    @EruptRouter(authIndex = 1, verifyType = EruptRouter.VerifyType.ERUPT, cloudProxy = false)
    public R<List<TableViewVo>> list(@PathVariable("erupt") String erupt) {
        return R.ok(eruptTableViewService.list(erupt));
    }

    /**
     * Save a new view.
     *
     * @param erupt Model name
     */
    @PostMapping("/{erupt}")
    @EruptRouter(authIndex = 1, verifyType = EruptRouter.VerifyType.ERUPT, cloudProxy = false)
    public R<TableViewVo> add(@PathVariable("erupt") String erupt, @RequestBody TableViewInput input) {
        return R.ok(eruptTableViewService.add(erupt, input));
    }

    /**
     * Save over, rename or share a view; its creator or a super admin only.
     *
     * @param erupt Model name
     * @param id    View id
     */
    @PutMapping("/{erupt}/{id}")
    @EruptRouter(authIndex = 1, verifyType = EruptRouter.VerifyType.ERUPT, cloudProxy = false)
    public R<TableViewVo> update(@PathVariable("erupt") String erupt, @PathVariable("id") Long id, @RequestBody TableViewInput input) {
        return R.ok(eruptTableViewService.update(erupt, id, input));
    }

    /**
     * Delete a view; its creator or a super admin only.
     *
     * @param erupt Model name
     * @param id    View id
     */
    @DeleteMapping("/{erupt}/{id}")
    @EruptRouter(authIndex = 1, verifyType = EruptRouter.VerifyType.ERUPT, cloudProxy = false)
    public R<Void> delete(@PathVariable("erupt") String erupt, @PathVariable("id") Long id) {
        eruptTableViewService.delete(erupt, id);
        return R.ok();
    }

}
