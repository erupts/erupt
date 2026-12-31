package xyz.erupt.security.interceptor;

import jakarta.annotation.Resource;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.event.ContextRefreshedEvent;
import org.springframework.context.event.EventListener;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatus;
import org.springframework.lang.NonNull;
import org.springframework.stereotype.Service;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.AsyncHandlerInterceptor;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;
import xyz.erupt.core.annotation.EruptRouter;
import xyz.erupt.core.constant.EruptConst;
import xyz.erupt.core.constant.EruptRestPath;
import xyz.erupt.core.context.MetaContext;
import xyz.erupt.core.context.MetaErupt;
import xyz.erupt.core.context.MetaUser;
import xyz.erupt.core.module.MetaUserinfo;
import xyz.erupt.core.prop.EruptProp;
import xyz.erupt.core.service.EruptCoreService;
import xyz.erupt.core.util.EruptSpringUtil;
import xyz.erupt.core.view.EruptModel;
import xyz.erupt.core.interceptor.SessionScopeGuard;
import xyz.erupt.security.service.OperationService;
import xyz.erupt.upms.constant.EruptReqHeaderConst;
import xyz.erupt.upms.constant.SessionKey;
import xyz.erupt.upms.service.EruptTokenService;
import xyz.erupt.upms.service.EruptSiteSettingService;
import xyz.erupt.upms.service.EruptSessionService;
import xyz.erupt.upms.service.EruptUserService;

import java.io.IOException;
import java.util.Collections;
import java.util.List;

/**
 * @author YuePeng
 * date 2019-12-05.
 */
@Service
@Order
@Slf4j
public class EruptSecurityInterceptor implements AsyncHandlerInterceptor {

    @Resource
    private EruptUserService eruptUserService;

    @Resource
    private EruptProp eruptProp;

    @Resource
    private EruptSiteSettingService eruptSiteSettingService;

    @Resource
    private EruptTokenService eruptTokenService;

    @Resource
    private OperationService operationService;

    @Resource
    private EruptSessionService sessionService;

    // Modules that mint narrowed sessions register a guard; none is the common case
    @Autowired(required = false)
    private List<SessionScopeGuard> scopeGuards = Collections.emptyList();

    /**
     * Whether every registered {@link SessionScopeGuard} lets this request through. Public so the
     * erupt-cloud-server interceptor, which verifies tokens of its own, applies the same scopes.
     */
    public boolean scopeAllows(String token, HttpServletRequest request, EruptRouter eruptRouter) {
        for (SessionScopeGuard guard : scopeGuards) {
            if (!guard.allow(token, request, eruptRouter)) return false;
        }
        return true;
    }

    /**
     * An ERUPT route is authorized against the erupt its path names and a MENU route against its verifyHandler,
     * so one that lacks it can only fail at request time. Found here instead, when the application starts.
     */
    @EventListener
    public void checkRoutes(ContextRefreshedEvent event) {
        event.getApplicationContext().getBeansOfType(RequestMappingHandlerMapping.class).values().forEach(mapping ->
                mapping.getHandlerMethods().forEach((info, method) -> {
                    EruptRouter eruptRouter = method.getMethodAnnotation(EruptRouter.class);
                    if (null == eruptRouter) return;
                    if (eruptRouter.verifyType() == EruptRouter.VerifyType.MENU && eruptRouter.verifyHandler().isInterface()) {
                        throw new IllegalStateException("@EruptRouter(verifyType = MENU) needs a verifyHandler: " + method);
                    }
                    if (eruptRouter.verifyType() != EruptRouter.VerifyType.ERUPT) return;
                    for (String pattern : info.getPatternValues()) {
                        if (!pattern.contains(EruptRestPath.ERUPT_NAME_HOLDER)) {
                            throw new IllegalStateException("@EruptRouter(verifyType = ERUPT) needs the path variable "
                                    + EruptRestPath.ERUPT_NAME_HOLDER + ": " + pattern + " → " + method);
                        }
                    }
                }));
    }

    @Override
    public boolean preHandle(@NonNull HttpServletRequest request, @NonNull HttpServletResponse response, @NonNull Object handler) throws IOException {
        EruptRouter eruptRouter = null;
        if (handler instanceof HandlerMethod handlerMethod) {
            eruptRouter = handlerMethod.getMethodAnnotation(EruptRouter.class);
        }
        if (null == eruptRouter) return true;
        String token = null;
        String eruptName = null;
        String parentEruptName = null;
        if (eruptRouter.verifyMethod() == EruptRouter.VerifyMethod.HEADER) {
            token = request.getHeader(EruptReqHeaderConst.ERUPT_HEADER_TOKEN);
            eruptName = request.getHeader(EruptReqHeaderConst.ERUPT_HEADER_KEY);
            parentEruptName = request.getHeader(EruptReqHeaderConst.ERUPT_PARENT_HEADER_KEY);
        } else if (eruptRouter.verifyMethod() == EruptRouter.VerifyMethod.PARAM) {
            token = request.getParameter(EruptReqHeaderConst.URL_ERUPT_PARAM_TOKEN);
            eruptName = request.getParameter(EruptReqHeaderConst.URL_ERUPT_PARAM_KEY);
            parentEruptName = request.getParameter(EruptReqHeaderConst.URL_ERUPT_PARENT_PARAM_KEY);
        }
        if (eruptRouter.verifyType().equals(EruptRouter.VerifyType.ERUPT)) {
            // WithRemote: an erupt-cloud node erupt ("nodeName.eruptName") has no local class, and a
            // server-owned API (@EruptRouter(cloudProxy = false)) answers for it here instead of being
            // forwarded to the node, so the placeholder model is what the checks below run against.
            EruptModel erupt = EruptCoreService.getEruptWithRemote(eruptName);
            if (null == erupt) {
                log.warn("Erupt not found: {}", eruptName);
                response.setStatus(HttpStatus.NOT_FOUND.value());
                return false;
            }
            MetaContext.register(new MetaErupt(eruptName, eruptName));
            // The header only claims an erupt, the route serves the one in its path: an open erupt opens itself alone
            if (!erupt.getErupt().authVerify() && erupt.getEruptName()
                    .equalsIgnoreCase(EruptRouter.VerifyHandler.pathVariable(request, EruptRestPath.ERUPT_VAR))) return true;
        }
        if (null == token || null == sessionService.get(SessionKey.TOKEN_OLINE + token)) {
            response.setStatus(HttpStatus.UNAUTHORIZED.value());
            response.sendError(HttpStatus.UNAUTHORIZED.value());
            return false;
        }
        MetaUserinfo metaUserinfo = eruptUserService.getSimpleUserInfo();
        if (null == metaUserinfo) {
            response.setStatus(HttpStatus.UNAUTHORIZED.value());
            response.sendError(HttpStatus.UNAUTHORIZED.value());
            return false;
        }
        // maintenance mode (site settings): a non-administrator's session ends at its next request
        if (eruptSiteSettingService.maintenanceActive() && !metaUserinfo.isSuperAdmin()) {
            eruptTokenService.logoutToken(metaUserinfo.getAccount(), token);
            response.setStatus(HttpStatus.UNAUTHORIZED.value());
            response.sendError(HttpStatus.UNAUTHORIZED.value());
            return false;
        }
        MetaContext.registerToken(token);
        MetaContext.register(new MetaUser(metaUserinfo.getId(), metaUserinfo.getAccount(), metaUserinfo.getUsername(), metaUserinfo.getTenantId()));
        if (!this.scopeAllows(token, request, eruptRouter)) {
            response.setStatus(HttpStatus.FORBIDDEN.value());
            response.sendError(HttpStatus.FORBIDDEN.value());
            return false;
        }
        //Permission verification
        switch (eruptRouter.verifyType()) {
            case LOGIN -> {

            }
            case MENU -> {
                String authStr = eruptRouter.verifyHandler().isInterface() ? null
                        : EruptSpringUtil.getBean(eruptRouter.verifyHandler()).convertAuthStr(eruptRouter, request);
                if (null == authStr || null == eruptUserService.getEruptMenuByValue(authStr)) {
                    response.setStatus(HttpStatus.FORBIDDEN.value());
                    response.sendError(HttpStatus.FORBIDDEN.value());
                    return false;
                }
                MetaContext.register(new MetaErupt(null, authStr));
            }
            case ERUPT -> {
                // the erupt the route serves: its {erupt} path variable, which has to be the erupt the client named
                String authStr = EruptRouter.VerifyHandler.pathVariable(request, EruptRestPath.ERUPT_VAR);
                if (null == authStr) {
                    response.setStatus(HttpStatus.NOT_FOUND.value());
                    return false;
                }
                EruptModel eruptModel = EruptCoreService.getEruptWithRemote(eruptName);
                if (StringUtils.isNotBlank(parentEruptName)) {
                    // The client claims this request serves a sub-form of parentEruptName; verify the
                    // nesting relation against annotation metadata, then authorize by the parent's menu.
                    EruptModel eruptParentModel = EruptCoreService.getEruptWithRemote(parentEruptName);
                    // a node erupt's nesting is known to its node only: the cloud server has already held the
                    // child to its parent's node, so the parent's menu is what is left to check
                    boolean nested = null != eruptParentModel && (eruptModel.isRemote()
                            ? eruptParentModel.isRemote() && eruptParentModel.getRemoteNode().equals(eruptModel.getRemoteNode())
                            : EruptCoreService.isEruptNested(eruptParentModel, eruptModel.getEruptName()));
                    if (!nested) {
                        response.setStatus(HttpStatus.NOT_FOUND.value());
                        return false;
                    }
                    if (authStr.equalsIgnoreCase(eruptModel.getEruptName())) {
                        authStr = eruptParentModel.getEruptName();
                    } else {
                        // the route serves the parent itself: the parent's own rights decide, not the child's
                        MetaContext.register(new MetaErupt(eruptParentModel.getEruptName(), eruptParentModel.getEruptName()));
                    }
                    eruptModel = eruptParentModel;
                }
                if (!authStr.equalsIgnoreCase(eruptModel.getEruptName())) {
                    response.setStatus(HttpStatus.NOT_FOUND.value());
                    return false;
                }
                if (null == eruptUserService.getEruptMenuByValue(eruptModel.getEruptName())) {
                    if (!eruptRouter.highSafe()) {
                        if (null != eruptModel.getTags().get(EruptConst.FLOW_TAG)) {
                            return true;
                        }
                    }
                    response.setStatus(HttpStatus.FORBIDDEN.value());
                    response.sendError(HttpStatus.FORBIDDEN.value());
                    return false;
                }
            }
        }
        if (eruptProp.isRedisSessionRefresh()) eruptTokenService.refreshToken(token);
        return true;
    }

    @Override
    public void afterCompletion(@NonNull HttpServletRequest request, @NonNull HttpServletResponse response, @NonNull Object handler, Exception ex) {
        try {
            if (HttpStatus.OK.value() == response.getStatus()) {
                operationService.record(handler, ex);
            } else {
                operationService.record(handler, null == ex ? new RuntimeException(response.toString()) : ex);
            }
        } catch (Exception e) {
            log.error("operation record error", e);
        } finally {
            MetaContext.remove();
        }
    }

}
