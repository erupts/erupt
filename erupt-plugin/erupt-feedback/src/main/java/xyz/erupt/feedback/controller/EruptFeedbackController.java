package xyz.erupt.feedback.controller;

import jakarta.annotation.Resource;
import org.springframework.web.bind.annotation.*;
import xyz.erupt.core.annotation.EruptRouter;
import xyz.erupt.core.constant.EruptRestPath;
import xyz.erupt.core.view.R;
import xyz.erupt.feedback.pojo.FeedbackInput;
import xyz.erupt.feedback.pojo.FeedbackVo;
import xyz.erupt.feedback.service.EruptFeedbackService;

import java.util.List;

/**
 * Feedback written from the page. Any signed-in user reaches these routes; writing needs the
 * submit permission (a button menu granted per role), reading one needs to be its writer or to
 * hold the feedback table. cloudProxy = false: feedback lives on the server whatever node the
 * page's model belongs to.
 */
@RestController
@RequestMapping(EruptRestPath.ERUPT_API + "/feedback")
public class EruptFeedbackController {

    @Resource
    private EruptFeedbackService eruptFeedbackService;

    @PostMapping
    @EruptRouter(verifyType = EruptRouter.VerifyType.LOGIN, cloudProxy = false)
    public R<FeedbackVo> add(@RequestBody FeedbackInput input) {
        return R.ok(eruptFeedbackService.add(input));
    }

    @GetMapping("/mine")
    @EruptRouter(verifyType = EruptRouter.VerifyType.LOGIN, cloudProxy = false)
    public R<List<FeedbackVo>> mine() {
        return R.ok(eruptFeedbackService.mine());
    }

    @GetMapping("/{id}")
    @EruptRouter(verifyType = EruptRouter.VerifyType.LOGIN, cloudProxy = false)
    public R<FeedbackVo> get(@PathVariable("id") Long id) {
        return R.ok(eruptFeedbackService.get(id));
    }

    @DeleteMapping("/{id}")
    @EruptRouter(verifyType = EruptRouter.VerifyType.LOGIN, cloudProxy = false)
    public R<Void> delete(@PathVariable("id") Long id) {
        eruptFeedbackService.delete(id);
        return R.ok();
    }

}
