package xyz.erupt.upms.model;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import lombok.Getter;
import lombok.Setter;
import org.hibernate.annotations.ColumnDefault;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.annotations.TenantId;
import org.hibernate.type.SqlTypes;
import xyz.erupt.annotation.Erupt;
import xyz.erupt.annotation.EruptField;
import xyz.erupt.annotation.EruptI18n;
import xyz.erupt.annotation.config.QueryExpression;
import xyz.erupt.annotation.constant.AnnotationConst;
import xyz.erupt.annotation.expr.ExprBool;
import xyz.erupt.annotation.sub_erupt.Filter;
import xyz.erupt.annotation.sub_erupt.OpenWay;
import xyz.erupt.annotation.sub_erupt.RowOperation;
import xyz.erupt.annotation.sub_erupt.Tpl;
import xyz.erupt.annotation.sub_field.Edit;
import xyz.erupt.annotation.sub_field.EditType;
import xyz.erupt.annotation.sub_field.View;
import xyz.erupt.annotation.sub_field.sub_edit.BoolType;
import xyz.erupt.annotation.sub_field.sub_edit.Search;
import xyz.erupt.core.constant.MenuStatus;
import xyz.erupt.core.module.MetaMenu;
import xyz.erupt.jpa.model.MetaModelUpdateVo;
import xyz.erupt.upms.handler.BoardPublishMenu;
import xyz.erupt.upms.handler.ViaMenuValueCtrl;
import xyz.erupt.upms.helper.UpmsTenant;
import xyz.erupt.upms.model.input.MenuPublishModal;
import xyz.erupt.upms.service.EruptBoardService;

/**
 * A workbench: a page of the widgets modules offer ({@code EruptWidget}), arranged for a job the way the
 * home page is arranged for everyone. Defined here, laid out on its own page, put on the menu like any
 * other page: whoever holds that menu opens it, and sees it as it was laid out.
 * <p>
 * A module brings one of its own by declaring its menu ({@link #menu}) and laying it out in
 * {@code resources/workbench/<code>.json}, a list of {@link xyz.erupt.upms.vo.WidgetTile}. That file is what everyone
 * starts from until somebody arranges it, so a later version of the module may still change it.
 * <p>
 * A tenant's own row stands in for the platform's of the same code, whole: a tenant that arranges a workbench of the
 * platform gets one, and is given the platform's again once it is gone. The home page is a row too, {@link #HOME}, not listed
 * and never another tenant's: it shows its widgets to everyone, whatever menus they hold.
 * <p>
 * It shows what modules offer, as they offer it. Choosing data and drawing charts is erupt-cube's.
 *
 * @author YuePeng
 * date 2026/12/30
 */
@Entity
@Table(name = "e_upms_board", uniqueConstraints = @UniqueConstraint(name = "uk_upms_board_code", columnNames = {"tenantId", "code"}))
@EruptI18n
@Erupt(
        name = "Workbench",
        dataProxy = EruptBoardService.class,
        orderBy = "EruptBoard.updateTime desc",
        filter = @Filter("EruptBoard.code <> '" + EruptBoard.HOME + "'"),
        rowOperation = {
                @RowOperation(code = "arrange", title = "Arrange", icon = "fa fa-th-large",
                        mode = RowOperation.Mode.SINGLE, type = RowOperation.Type.TPL,
                        show = @ExprBool(exprHandler = ViaMenuValueCtrl.class, params = EruptBoard.EDIT_PERMISSION),
                        tpl = @Tpl(path = EruptBoard.PAGE + "{code}" + EruptBoard.ARRANGE, openWay = OpenWay.ROUTER)),
                @RowOperation(code = "sendToMenu", title = "Send to Menu", icon = "fa fa-send",
                        mode = RowOperation.Mode.SINGLE,
                        show = @ExprBool(exprHandler = ViaMenuValueCtrl.class, params = EruptBoard.EDIT_PERMISSION),
                        eruptClass = MenuPublishModal.class,
                        operationHandler = BoardPublishMenu.class)
        }
)
@Getter
@Setter
public class EruptBoard extends MetaModelUpdateVo {

    // the type of a menu that opens a workbench, its value the workbench's code
    public static final String MENU_TYPE = "board";

    // the page of a workbench, its code after it
    public static final String PAGE = "/board/";

    // opened from the list a workbench is to be arranged, opened from its menu it is looked at
    public static final String ARRANGE = "?arrange";

    // the board every user has without anyone defining it: their home page
    public static final String HOME = "home";

    // the edit button of the workbench list: who holds it lays the workbenches out
    public static final String EDIT_PERMISSION = "EruptBoard@EDIT";

    // the menu of a workbench a module brings
    public static MetaMenu menu(String code, String name, String icon, MetaMenu parent, int sort) {
        return MetaMenu.createSimpleMenu(menuCode(code), name, code, parent, sort, icon, MENU_TYPE, MenuStatus.OPEN);
    }

    public static String menuCode(String board) {
        return MENU_TYPE + "-" + board;
    }

    // Owner tenant, UpmsTenant.PLATFORM for the platform, restricted and stamped by Hibernate
    // (see UpmsTenantIdentifierResolver)
    @TenantId
    @ColumnDefault("'" + UpmsTenant.PLATFORM + "'")
    @Column(length = AnnotationConst.CODE_LENGTH, nullable = false)
    private String tenantId;

    // Made when the workbench is, and never the user's to set: it is the value of the workbench's menu, where
    // a code that named another page would pass for that page's permission, and what a tenant's
    // row stands in for the platform's by
    @Column(length = AnnotationConst.CODE_LENGTH, nullable = false)
    @EruptField(views = @View(title = "code", sortable = true))
    private String code;

    @EruptField(
            views = @View(title = "name", sortable = true),
            edit = @Edit(title = "name", notNull = true, search = @Search(operator = QueryExpression.LIKE))
    )
    private String name;

    @EruptField(
            views = @View(title = "status", sortable = true),
            edit = @Edit(
                    title = "status",
                    type = EditType.BOOLEAN,
                    notNull = true,
                    search = @Search,
                    boolType = @BoolType(trueText = "Enable", falseText = "Disable")
            )
    )
    private Boolean status = true;

    @EruptField(
            views = @View(title = "remark"),
            edit = @Edit(title = "remark", type = EditType.TEXTAREA)
    )
    private String remark;

    // the layout, a list of xyz.erupt.upms.vo.WidgetTile as one JSON document; null while nobody arranged it
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(length = AnnotationConst.CONFIG_LENGTH)
    private String config;

    // seconds between reloads of the page, 0 for none
    private Integer refresh;

}
