package xyz.erupt.upms.model;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;
import org.hibernate.annotations.ColumnDefault;
import org.hibernate.annotations.TenantId;
import xyz.erupt.annotation.Erupt;
import xyz.erupt.annotation.EruptField;
import xyz.erupt.annotation.EruptExtensible;
import xyz.erupt.annotation.EruptI18n;
import xyz.erupt.annotation.config.QueryExpression;
import xyz.erupt.annotation.constant.AnnotationConst;
import xyz.erupt.annotation.expr.ExprBool;
import xyz.erupt.annotation.sub_erupt.Filter;
import xyz.erupt.annotation.sub_erupt.Layout;
import xyz.erupt.annotation.sub_erupt.LinkTree;
import xyz.erupt.annotation.sub_erupt.RowOperation;
import xyz.erupt.annotation.sub_field.Edit;
import xyz.erupt.annotation.sub_field.EditType;
import xyz.erupt.annotation.sub_field.Readonly;
import xyz.erupt.annotation.sub_field.View;
import xyz.erupt.annotation.sub_field.ViewType;
import xyz.erupt.annotation.sub_field.sub_edit.*;
import xyz.erupt.core.constant.RegexConst;
import xyz.erupt.core.module.MetaUserinfo;
import xyz.erupt.upms.handler.AdminScopeFilter;
import xyz.erupt.upms.handler.ViaMenuValueCtrl;
import xyz.erupt.upms.helper.HyperModelCreatorVo;
import xyz.erupt.upms.helper.UpmsSecurityHelper;
import xyz.erupt.upms.helper.UpmsTenant;
import xyz.erupt.upms.model.converter.StringSetJsonConverter;
import xyz.erupt.upms.model.data_proxy.EruptOrgFetchHandler;
import xyz.erupt.upms.model.data_proxy.EruptUserDataProxy;
import xyz.erupt.upms.model.filter.EruptMenuViewFilter;
import xyz.erupt.upms.model.input.ResetMfaExec;
import xyz.erupt.upms.model.input.ResetPassword;
import xyz.erupt.upms.model.input.ResetPasswordExec;

import java.util.Date;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * @author YuePeng
 * date 2018-11-22.
 */
@Entity
@Table(name = "e_upms_user", uniqueConstraints = @UniqueConstraint(name = "uk_upms_user_account", columnNames = {"tenantId", "account"}))
@Erupt(
        name = "User Management",
        dataProxy = EruptUserDataProxy.class,
        linkTree = @LinkTree(field = "eruptOrg"),
        orderBy = "EruptUser.id",
        // an administrator narrowed to some organizations sees their users only (UpmsAdminScope)
        filter = @Filter(conditionHandler = AdminScopeFilter.class, params = AdminScopeFilter.USER),
        layout = @Layout(tableLeftFixed = 1),
        rowOperation = {
                @RowOperation(code = "resetPwd", title = "Reset Password",
                        icon = "fa fa-refresh",
                        mode = RowOperation.Mode.SINGLE,
                        // a button menu under the user menu: granted to a role like any other permission
                        show = @ExprBool(exprHandler = ViaMenuValueCtrl.class, params = EruptUser.RESET_PWD_PERMISSION),
                        eruptClass = ResetPassword.class,
                        operationHandler = ResetPasswordExec.class),
                // Recovery path for a user who lost both the authenticator and every recovery code
                @RowOperation(code = "resetMfa", title = "Reset MFA",
                        icon = "fa fa-mobile",
                        mode = RowOperation.Mode.SINGLE,
                        show = @ExprBool(exprHandler = ViaMenuValueCtrl.class, params = EruptUser.RESET_MFA_PERMISSION),
                        callHint = "upms.mfa.reset_hint",
                        ifExpr = "item.mfaEnabled",
                        ifExprBehavior = RowOperation.IfExprBehavior.DISABLE,
                        operationHandler = ResetMfaExec.class)
        }
)
@EruptI18n
@EruptExtensible
@Getter
@Setter
public class EruptUser extends HyperModelCreatorVo implements UpmsSecurityHelper.PasswordHolder {

    // value of the button menu that grants resetting another user's password
    public static final String RESET_PWD_PERMISSION = "erupt-user-reset-pwd";

    // value of the button menu that grants resetting another user's MFA
    public static final String RESET_MFA_PERMISSION = "erupt-user-reset-mfa";

    // Owner tenant, UpmsTenant.PLATFORM for the platform. Hibernate restricts every query to the
    // session's tenant and stamps it on insert, see UpmsTenantIdentifierResolver; the same column
    // sits on every other entity mapped to this table
    @TenantId
    @ColumnDefault("'" + UpmsTenant.PLATFORM + "'")
    @Column(length = AnnotationConst.CODE_LENGTH, nullable = false)
    private String tenantId;

    // Set by the user themselves (profile dialog) or an SSO provider, so the admin form only shows it
    @Column(length = 1023)
    @EruptField(
            views = @View(title = "Avatar", type = ViewType.AVATAR, width = "60px"),
            edit = @Edit(title = "Avatar", show = false)
    )
    private String avatar;

    @Column(length = AnnotationConst.CODE_LENGTH)
    @EruptField(
            views = @View(title = "Account", sortable = true),
            // security state: granted, revoked and identified through a reviewed form, never a grid cell
            edit = @Edit(title = "Account", desc = "Login account", notNull = true, cellEdit = false,
                    search = @Search(operator = QueryExpression.LIKE))
    )
    private String account;

    @EruptField(
            views = @View(title = "Full Name", sortable = true),
            edit = @Edit(title = "Full Name", notNull = true, search = @Search(operator = QueryExpression.LIKE))
    )
    private String name;

    @EruptField(
            views = @View(title = "Account Status", sortable = true),
            edit = @Edit(
                    title = "Account Status",
                    search = @Search,
                    type = EditType.BOOLEAN,
                    notNull = true,
                    boolType = @BoolType(
                            trueText = "Activate",
                            falseText = "Locked"
                    )
            )
    )
    private Boolean status = true;

    @EruptField(
            edit = @Edit(title = "Phone", search = @Search(operator = QueryExpression.LIKE), inputType = @InputType)
    )
    private String phone;

    @EruptField(
            edit = @Edit(title = "Email", search = @Search(operator = QueryExpression.LIKE), inputType = @InputType(regex = RegexConst.EMAIL_REGEX))
    )
    private String email;

    @EruptField(
            views = @View(title = "Admin User", sortable = true),
            edit = @Edit(
                    title = "Admin User", notNull = true, search = @Search, cellEdit = false
            )
    )
    private Boolean isAdmin = false;

    @ManyToOne
    @EruptField(
            views = @View(title = "Home Menu", column = "name"),
            edit = @Edit(
                    title = "Home Menu",
                    type = EditType.REFERENCE_TREE,
                    referenceTreeType = @ReferenceTreeType(pid = "parentMenu.id"),
                    filter = @Filter(conditionHandler = EruptMenuViewFilter.class)
            )
    )
    private EruptMenu eruptMenu;

    @ManyToMany(fetch = FetchType.EAGER)
    @JoinTable(
            name = "e_upms_user_role",
            joinColumns = @JoinColumn(name = "user_id", referencedColumnName = "id"),
            inverseJoinColumns = @JoinColumn(name = "role_id", referencedColumnName = "id"),
            foreignKey = @ForeignKey(name = "fk_user_role_user"),
            inverseForeignKey = @ForeignKey(name = "fk_user_role_role")
    )
    @OrderBy
    @EruptField(
            views = @View(title = "Role"),
            edit = @Edit(
                    title = "Role",
                    type = EditType.CHECKBOX
            )
    )
    private Set<EruptRole> roles;

    @Transient
    @EruptField(
            edit = @Edit(title = "Organization", type = EditType.GROUP,
                    groupType = @GroupType(fields = {"eruptOrg", "eruptPost", "headOrg", "divisionOrg"})
            )
    )
    private String orgGroup;

    @ManyToOne
    @EruptField(
            views = @View(title = "Org", column = "name"),
            edit = @Edit(title = "Org", type = EditType.REFERENCE_TREE, referenceTreeType = @ReferenceTreeType(pid = "parentOrg.id"),
                    filter = @Filter(conditionHandler = AdminScopeFilter.class, params = AdminScopeFilter.ORG))
    )
    private EruptOrg eruptOrg;

    @ManyToOne
    @EruptField(
            views = @View(title = "Post", column = "name"),
            edit = @Edit(title = "Post", type = EditType.REFERENCE_TREE, search = @Search)
    )
    private EruptPost eruptPost;

    @ElementCollection(fetch = FetchType.EAGER)
    @CollectionTable(name = "e_upms_user_org_head", joinColumns = @JoinColumn(name = "id"))
    @EruptField(
            views = @View(title = "Responsible Org", column = "name"),
            edit = @Edit(title = "Responsible Org", type = EditType.MULTI_CHOICE, multiChoiceType =
            @MultiChoiceType(type = MultiChoiceType.Type.SELECT, fetchHandler = EruptOrgFetchHandler.class))
    )
    private Set<Long> headOrg;

    @ElementCollection(fetch = FetchType.EAGER)
    @CollectionTable(name = "e_upms_user_org_division", joinColumns = @JoinColumn(name = "id"))
    @EruptField(
            views = @View(title = "Supervising Org", column = "name"),
            edit = @Edit(title = "Supervising Org", type = EditType.MULTI_CHOICE, multiChoiceType =
            @MultiChoiceType(type = MultiChoiceType.Type.SELECT, fetchHandler = EruptOrgFetchHandler.class))
    )
    private Set<Long> divisionOrg;

    @Transient
    @EruptField(
            edit = @Edit(title = "Password", type = EditType.GROUP,
                    groupType = @GroupType(fields = {"passwordA", "passwordB", "encrypt"})
            )
    )
    private String pwdGroup;

    private String password;

    @Transient
    @EruptField(
            edit = @Edit(title = "Password", readonly = @Readonly(add = false), type = EditType.PASSWORD)
    )
    private String passwordA;

    @Transient
    @EruptField(
            edit = @Edit(title = "Confirm Password", readonly = @Readonly(add = false), type = EditType.PASSWORD)
    )
    private String passwordB;

    @EruptField(
            views = @View(title = "Reset Pwd Time", width = "130px", sortable = true)
    )
    private Date resetPwdTime;

    @Column(name = "is_md5")
    @EruptField(
            edit = @Edit(
                    title = "Encrypt", type = EditType.BOOLEAN, notNull = true,
                    readonly = @Readonly(add = false),
                    boolType = @BoolType(
                            trueText = "Encrypt",
                            falseText = "No Encrypt"
                    )
            )
    )
    private Boolean encrypt = true;

    @Column(length = 64)
    private String salt;

    @Column(length = 20)
    private String encryptType;

    @Transient
    @EruptField(
            edit = @Edit(title = "Security", type = EditType.GROUP,
                    groupType = @GroupType(fields = {"expireDate", "mfaEnabled", "whiteIp"}, collapsed = true)
            )
    )
    private String securityGroup;

    @EruptField(
            views = @View(title = "Account Expiry", sortable = true),
            edit = @Edit(title = "Account Expiry", cellEdit = false)
    )
    private Date expireDate;

    @EruptField(
            views = @View(title = "MFA", sortable = true),
            // allowChange = false keeps the flag out of every inbound payload: MFA is granted by
            // enrolling an authenticator and revoked through Reset MFA, never by editing this form
            edit = @Edit(title = "MFA", type = EditType.BOOLEAN, search = @Search, cellEdit = false, show = false,
                    readonly = @Readonly(allowChange = false),
                    boolType = @BoolType(trueText = "Enabled", falseText = "Disabled"))
    )
    private Boolean mfaEnabled = false;

    // Credentials: never annotated with @EruptField, so they are excluded from every view,
    // form and export the framework generates
    @Column(length = 64)
    private String mfaSecret;

    // A JSON array in one column rather than a side table: the set is tiny, always read
    // whole and never queried by SQL. REMARK_LENGTH leaves room to raise the code count,
    // which matters because ddl-auto=update can never widen a column later.
    @Convert(converter = StringSetJsonConverter.class)
    @Column(length = AnnotationConst.REMARK_LENGTH)
    private Set<String> mfaRecoveryCodes;

    @Column(length = AnnotationConst.REMARK_LENGTH)
    @EruptField(
            edit = @Edit(
                    title = "IP Whitelist",
                    desc = "Separate IPs with newline; CIDR masks allowed (e.g. 192.168.0.0/24, 2001:db8::/32); leave empty for no auth check",
                    type = EditType.TEXTAREA
            )
    )
    private String whiteIp;

    @Column(length = AnnotationConst.REMARK_LENGTH)
    @EruptField(
            edit = @Edit(
                    title = "remark",
                    type = EditType.TEXTAREA
            )
    )
    private String remark;

    public EruptUser() {
    }

    public EruptUser(Long id) {
        this.setId(id);
    }

    public MetaUserinfo toMetaUser() {
        MetaUserinfo metaUserinfo = new MetaUserinfo();
        metaUserinfo.setId(this.getId());
        // sessions keep the null-means-platform convention of MetaUser and the modules built on it
        metaUserinfo.setTenantId(UpmsTenant.isPlatform(this.tenantId) ? null : this.tenantId);
        metaUserinfo.setSuperAdmin(this.getIsAdmin());
        metaUserinfo.setAccount(this.getAccount());
        metaUserinfo.setUsername(this.getName());
        Optional.ofNullable(this.getRoles()).ifPresent(it -> metaUserinfo.setRoles(it.stream().map(EruptRole::getCode).collect(Collectors.toList())));
        Optional.ofNullable(this.getEruptPost()).ifPresent(it -> metaUserinfo.setPost(it.getCode()));
        Optional.ofNullable(this.getEruptOrg()).ifPresent(it -> metaUserinfo.setOrg(it.getCode()));
        return metaUserinfo;
    }

}