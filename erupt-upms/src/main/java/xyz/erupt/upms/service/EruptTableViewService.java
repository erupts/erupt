package xyz.erupt.upms.service;

import jakarta.annotation.Resource;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import com.google.gson.JsonElement;
import com.google.gson.JsonParser;
import xyz.erupt.annotation.Vis;
import xyz.erupt.core.exception.EruptWebApiRuntimeException;
import xyz.erupt.core.i18n.I18nTranslate;
import xyz.erupt.core.service.EruptCoreService;
import xyz.erupt.core.service.EruptVisSource;
import xyz.erupt.core.util.VisLayout;
import xyz.erupt.core.view.EruptModel;
import xyz.erupt.jpa.dao.EruptDao;
import xyz.erupt.upms.model.EruptTableView;
import xyz.erupt.upms.model.EruptUserVo;
import xyz.erupt.upms.vo.TableViewInput;
import xyz.erupt.upms.vo.TableViewVo;

import java.nio.charset.StandardCharsets;
import java.util.Comparator;
import java.util.Date;
import java.util.List;

/**
 * The views users save over the table of a model. Whoever may open the model may list its shared
 * views and keep private ones of their own; anyone may share a view, and only its creator or a
 * super admin may change or delete it. The tenant is applied by Hibernate (see {@link EruptTableView}).
 * <p>
 * A view may carry a layout of its own (a board, a calendar, cards ...) drawn by the user rather
 * than declared with {@code @Vis}: it is checked by {@link VisLayout} when saved, and found again
 * by its code {@code view.<id>} when the page writes through it (a card moved on the board).
 *
 * @author YuePeng
 * date 2026/12/04
 */
@Service
public class EruptTableViewService implements EruptVisSource {

    // the code of the layout a view carries, as the page sends it back with a write
    public static final String VIS_PREFIX = "view.";

    // the member of the settings holding the view's own layout
    static final String LAYOUT = "layout";

    static final int MAX_NAME = 64;

    // the document is a table's settings, not data: a few kilobytes at most
    static final int MAX_CONFIG = 64 * 1024;

    // views one user keeps on one model, shared ones included
    static final int MAX_VIEWS = 100;

    @Resource
    private EruptDao eruptDao;

    @Resource
    private EruptUserService eruptUserService;

    // the shared views first, then the user's own private ones, each in the order they were made
    public List<TableViewVo> list(String erupt) {
        Long uid = eruptUserService.getCurrentUid();
        boolean superAdmin = this.superAdmin();
        return eruptDao.lambdaQuery(EruptTableView.class)
                .eq(EruptTableView::getErupt, erupt)
                .or(q -> q.eq(EruptTableView::getShared, true)
                        .with(EruptTableView::getCreateUser).eq(EruptUserVo::getId, uid).with())
                .list().stream()
                .sorted(Comparator.comparing((EruptTableView it) -> !Boolean.TRUE.equals(it.getShared()))
                        .thenComparing(EruptTableView::getCreateTime, Comparator.nullsLast(Comparator.naturalOrder()))
                        .thenComparing(EruptTableView::getId))
                .map(it -> TableViewVo.of(it, uid, superAdmin)).toList();
    }

    @Transactional
    public TableViewVo add(String erupt, TableViewInput input) {
        Long uid = eruptUserService.getCurrentUid();
        long count = eruptDao.lambdaQuery(EruptTableView.class).eq(EruptTableView::getErupt, erupt)
                .with(EruptTableView::getCreateUser).eq(EruptUserVo::getId, uid).with().count();
        if (count >= MAX_VIEWS) throw new EruptWebApiRuntimeException(I18nTranslate.$translate("Too many saved views"));
        EruptTableView view = new EruptTableView();
        view.setErupt(erupt);
        this.apply(view, input);
        eruptDao.persist(view);
        return TableViewVo.of(view, uid, this.superAdmin());
    }

    @Transactional
    public TableViewVo update(String erupt, Long id, TableViewInput input) {
        EruptTableView view = this.editable(erupt, id);
        this.apply(view, input);
        return TableViewVo.of(eruptDao.mergeAndFlush(view), eruptUserService.getCurrentUid(), this.superAdmin());
    }

    @Transactional
    public void delete(String erupt, Long id) {
        eruptDao.delete(this.editable(erupt, id));
    }

    private void apply(EruptTableView view, TableViewInput input) {
        String name = null == input.getName() ? "" : input.getName().trim();
        if (name.isEmpty() || name.length() > MAX_NAME) {
            throw new EruptWebApiRuntimeException(I18nTranslate.$translate("Enter a view name of at most 64 characters"));
        }
        if (null == input.getConfig() || !input.getConfig().isJsonObject()) throw this.illegalConfig();
        String config = input.getConfig().toString();
        if (config.getBytes(StandardCharsets.UTF_8).length > MAX_CONFIG) throw this.illegalConfig();
        JsonElement layout = input.getConfig().getAsJsonObject().get(LAYOUT);
        if (null != layout && !layout.isJsonNull()) {
            // a model of an erupt-cloud node writes through its node, which knows its declared views alone
            EruptModel eruptModel = view.getErupt().contains(".") ? null : EruptCoreService.getErupt(view.getErupt());
            if (null == eruptModel) throw this.illegalConfig();
            VisLayout.resolve(eruptModel, layout, VIS_PREFIX, name);
        }
        view.setName(name);
        view.setShared(Boolean.TRUE.equals(input.getShared()));
        view.setConfig(config);
        view.setUpdateTime(new Date());
    }

    // a view of this model the current user may change: its creator's, or any for a super admin
    private EruptTableView editable(String erupt, Long id) {
        EruptTableView view = null == id ? null : eruptDao.find(EruptTableView.class, id);
        Long uid = eruptUserService.getCurrentUid();
        boolean mine = null != view && null != view.getCreateUser() && null != uid && uid.equals(view.getCreateUser().getId());
        // another user's private view is not even acknowledged
        if (null == view || !erupt.equals(view.getErupt()) || !mine && !Boolean.TRUE.equals(view.getShared()) && !this.superAdmin()) {
            throw new EruptWebApiRuntimeException(I18nTranslate.$translate("View not found"));
        }
        if (!mine && !this.superAdmin()) {
            throw new EruptWebApiRuntimeException(I18nTranslate.$translate("Only its creator can change this view"));
        }
        return view;
    }

    // the layout of a view the current user can open, by the code its writes send
    @Override
    public Vis find(EruptModel eruptModel, String code) {
        if (!code.startsWith(VIS_PREFIX)) return null;
        long id;
        try {
            id = Long.parseLong(code.substring(VIS_PREFIX.length()));
        } catch (NumberFormatException e) {
            return null;
        }
        EruptTableView view = eruptDao.find(EruptTableView.class, id);
        if (null == view || !eruptModel.getEruptName().equals(view.getErupt()) || null == view.getConfig()) return null;
        Long uid = eruptUserService.getCurrentUid();
        boolean mine = null != view.getCreateUser() && null != uid && uid.equals(view.getCreateUser().getId());
        if (!mine && !Boolean.TRUE.equals(view.getShared())) return null;
        JsonElement config = JsonParser.parseString(view.getConfig());
        JsonElement layout = config.isJsonObject() ? config.getAsJsonObject().get(LAYOUT) : null;
        if (null == layout || layout.isJsonNull()) return null;
        return VisLayout.resolve(eruptModel, layout, code, view.getName());
    }

    private boolean superAdmin() {
        return eruptUserService.getSimpleUserInfo().isSuperAdmin();
    }

    private EruptWebApiRuntimeException illegalConfig() {
        return new EruptWebApiRuntimeException(I18nTranslate.$translate("Illegal view settings"));
    }

}
