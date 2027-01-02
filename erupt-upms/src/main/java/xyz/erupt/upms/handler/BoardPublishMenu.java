package xyz.erupt.upms.handler;

import jakarta.annotation.Resource;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import xyz.erupt.annotation.fun.OperationHandler;
import xyz.erupt.core.config.GsonFactory;
import xyz.erupt.core.i18n.I18nTranslate;
import xyz.erupt.core.util.Erupts;
import xyz.erupt.jpa.dao.EruptDao;
import xyz.erupt.core.constant.MenuStatus;
import xyz.erupt.upms.helper.UpmsTenant;
import xyz.erupt.upms.model.EruptBoard;
import xyz.erupt.upms.model.EruptMenu;
import xyz.erupt.upms.model.input.MenuPublishModal;
import xyz.erupt.upms.service.EruptMenuService;

import java.util.List;

/**
 * Puts a workbench on the menu: an entry of the board type whose value is the workbench's code.
 *
 * @author YuePeng
 * date 2026/12/30
 */
@Component
public class BoardPublishMenu implements OperationHandler<EruptBoard, MenuPublishModal> {

    @Resource
    private EruptDao eruptDao;

    @Resource
    private EruptMenuService eruptMenuService;

    @Override
    @Transactional
    public String exec(List<EruptBoard> data, MenuPublishModal modal, String[] param) {
        // the menu is every tenant's
        Erupts.powerLegal(UpmsTenant.isPlatform(UpmsTenant.tenantId()));
        EruptBoard board = data.get(0);
        String code = EruptBoard.menuCode(board.getCode());
        Erupts.requireNull(eruptDao.lambdaQuery(EruptMenu.class).eq(EruptMenu::getCode, code).one(), I18nTranslate.$translate("upms.board_menu_exists"));
        Integer max = eruptDao.lambdaQuery(EruptMenu.class).max(EruptMenu::getSort);
        eruptDao.persist(new EruptMenu(code, modal.getName(), EruptBoard.MENU_TYPE, board.getCode(), MenuStatus.OPEN.getValue(),
                (null == max ? 0 : max) + 10, modal.getIcon(), modal.getEruptMenu()));
        eruptMenuService.flushMenuCache();
        // on the menu is not yet opened by anyone: the menu shows after a reload, and to the roles it is given to
        return "msg.success(" + GsonFactory.getGson().toJson(I18nTranslate.$translate("upms.board_on_menu")) + ", {nzDuration: 8000})";
    }

    @Override
    public MenuPublishModal eruptFormValue(List<EruptBoard> data, MenuPublishModal modal, String[] param) {
        modal.setName(data.get(0).getName());
        return modal;
    }

}
