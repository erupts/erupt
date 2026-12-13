package xyz.erupt.upms.handler;

import jakarta.annotation.Resource;
import org.springframework.stereotype.Service;
import xyz.erupt.annotation.fun.FilterHandler;
import xyz.erupt.linq.lambda.LambdaSee;
import xyz.erupt.upms.model.EruptOrg;
import xyz.erupt.upms.model.EruptRole;
import xyz.erupt.upms.model.EruptUser;
import xyz.erupt.upms.service.UpmsAdminScopeService;

/**
 * Narrows the user list, the organization picker of the user form and the role list to the reach
 * of the signed-in administrator ({@link UpmsAdminScopeService}). The parameter says which.
 *
 * @author YuePeng
 * date 2026-12-10
 */
@Service
public class AdminScopeFilter implements FilterHandler {

    public static final String USER = "user";

    public static final String ORG = "org";

    public static final String ROLE = "role";

    private static final String ID = LambdaSee.field(EruptOrg::getId);

    @Resource
    private UpmsAdminScopeService adminScopeService;

    @Override
    public String filter(String condition, String[] params) {
        String which = null == params || params.length == 0 ? USER : params[0];
        return switch (which) {
            case ORG -> UpmsAdminScopeService.in(EruptOrg.class.getSimpleName() + "." + ID, adminScopeService.orgs());
            case ROLE -> UpmsAdminScopeService.in(EruptRole.class.getSimpleName() + "." + ID, adminScopeService.roles());
            default -> UpmsAdminScopeService.in(EruptUser.class.getSimpleName() + "." + LambdaSee.field(EruptUser::getEruptOrg) + "." + ID, adminScopeService.orgs());
        };
    }

}
