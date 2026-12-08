package xyz.erupt.feedback.service;

import jakarta.annotation.Resource;
import org.apache.commons.lang3.StringUtils;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import xyz.erupt.core.exception.EruptNoLegalPowerException;
import xyz.erupt.core.exception.EruptWebApiRuntimeException;
import xyz.erupt.feedback.EruptFeedbackAutoConfiguration;
import xyz.erupt.feedback.constant.FeedbackKind;
import xyz.erupt.feedback.constant.FeedbackStatus;
import xyz.erupt.feedback.model.EruptFeedback;
import xyz.erupt.feedback.model.EruptFeedbackTarget;
import xyz.erupt.feedback.pojo.FeedbackInput;
import xyz.erupt.feedback.pojo.FeedbackVo;
import xyz.erupt.jpa.dao.EruptDao;
import xyz.erupt.upms.model.EruptUserVo;
import xyz.erupt.upms.service.EruptUserService;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

@Service
public class EruptFeedbackService {

    private static final int MAX_TARGETS = 20, MINE = 50;

    // the query parameter of the page link that frames the elements of a feedback
    public static final String LOCATE_PARAM = "erupt_feedback";

    @Resource
    private EruptDao eruptDao;

    @Resource
    private EruptUserService eruptUserService;

    // the page of a feedback, with the record it was written on opened (the table's own ?id= deep
    // link) and the feedback named, so the page frames its elements
    public static String locateLink(String route, Object id, Object recordId) {
        String link = route + (route.contains("?") ? "&" : "?") + LOCATE_PARAM + "=" + id;
        return null == recordId ? link : link + "&id=" + URLEncoder.encode(recordId.toString(), StandardCharsets.UTF_8);
    }

    // whoever holds the submit permission may write feedback
    public boolean canSubmit() {
        return null != eruptUserService.getEruptMenuByValue(EruptFeedbackAutoConfiguration.SUBMIT);
    }

    @Transactional
    public FeedbackVo add(FeedbackInput input) {
        if (!this.canSubmit()) throw new EruptNoLegalPowerException();
        String content = StringUtils.trimToEmpty(input.getContent());
        if (content.isEmpty()) throw new EruptWebApiRuntimeException("Feedback content is empty");
        List<FeedbackInput.Target> targets = Optional.ofNullable(input.getTargets()).orElse(List.of());
        if (targets.size() > MAX_TARGETS) throw new EruptWebApiRuntimeException("Too many elements: " + targets.size());
        EruptFeedback feedback = new EruptFeedback();
        feedback.setKind(Optional.ofNullable(input.getKind()).orElse(FeedbackKind.BUG));
        feedback.setStatus(FeedbackStatus.OPEN);
        feedback.setContent(cut(content, 4000));
        feedback.setRoute(cut(input.getRoute(), 500));
        feedback.setEruptName(cut(input.getEruptName(), 100));
        feedback.setRecordId(cut(input.getRecordId(), 100));
        feedback.setClient(cut(input.getClient(), 500));
        List<EruptFeedbackTarget> rows = new ArrayList<>();
        for (int i = 0; i < targets.size(); i++) {
            rows.add(target(targets.get(i), i + 1));
        }
        feedback.setTargets(rows);
        eruptDao.persist(feedback);
        return FeedbackVo.of(feedback);
    }

    // what the current user wrote, latest first, with how it was handled
    public List<FeedbackVo> mine() {
        Long uid = eruptUserService.getCurrentUid();
        return eruptDao.lambdaQuery(EruptFeedback.class)
                .eq(EruptFeedback::getCreateUser, new EruptUserVo(uid))
                .orderByDesc(EruptFeedback::getCreateTime)
                .limit(MINE)
                .list().stream().map(FeedbackVo::of).toList();
    }

    // one feedback, for its writer or for whoever may handle feedback
    public FeedbackVo get(Long id) {
        EruptFeedback feedback = eruptDao.find(EruptFeedback.class, id);
        if (null == feedback) throw new EruptWebApiRuntimeException("Feedback not found");
        boolean writer = null != feedback.getCreateUser() && feedback.getCreateUser().getId().equals(eruptUserService.getCurrentUid());
        if (!writer && null == eruptUserService.getEruptMenuByValue(EruptFeedback.class.getSimpleName())) {
            throw new EruptNoLegalPowerException();
        }
        return FeedbackVo.of(feedback);
    }

    // a feedback its writer takes back while nobody has taken it up
    @Transactional
    public void delete(Long id) {
        EruptFeedback feedback = eruptDao.find(EruptFeedback.class, id);
        if (null == feedback) return;
        if (null == feedback.getCreateUser() || !feedback.getCreateUser().getId().equals(eruptUserService.getCurrentUid())) {
            throw new EruptNoLegalPowerException();
        }
        if (feedback.getStatus() != FeedbackStatus.OPEN) throw new EruptWebApiRuntimeException("Feedback is being handled");
        eruptDao.getEntityManager().remove(feedback);
    }

    private static EruptFeedbackTarget target(FeedbackInput.Target in, int sort) {
        EruptFeedbackTarget target = new EruptFeedbackTarget();
        target.setSort(sort);
        target.setLabel(cut(in.getLabel(), 200));
        target.setSelector(cut(in.getSelector(), 2000));
        Optional.ofNullable(in.getContext()).ifPresent(c -> {
            target.setEruptName(cut(c.getErupt(), 200));
            target.setFieldName(cut(c.getField(), 100));
            target.setFieldTitle(cut(c.getFieldTitle(), 200));
            target.setView(c.getView());
            target.setDepth(c.getDepth());
            target.setTrail(cut(c.getTrail(), 500));
        });
        Optional.ofNullable(in.getAt()).ifPresent(at -> {
            target.setAtX(at.getX());
            target.setAtY(at.getY());
        });
        return target;
    }

    private static String cut(String value, int max) {
        return null == value || value.length() <= max ? value : value.substring(0, max);
    }

}
