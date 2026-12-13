package xyz.erupt.upms.handler;

import com.google.gson.reflect.TypeToken;
import jakarta.annotation.Resource;
import org.springframework.context.annotation.Lazy;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.context.request.RequestAttributes;
import org.springframework.web.context.request.RequestContextHolder;
import xyz.erupt.annotation.fun.FieldPowerHandler;
import xyz.erupt.core.config.GsonFactory;
import xyz.erupt.core.invoke.FieldPowerInvoke;
import xyz.erupt.jpa.dao.EruptDao;
import xyz.erupt.upms.constant.SessionKey;
import xyz.erupt.upms.model.EruptMenu;
import xyz.erupt.upms.model.EruptRole;
import xyz.erupt.upms.model.EruptUser;
import xyz.erupt.upms.service.EruptContextService;
import xyz.erupt.upms.service.EruptSessionService;
import xyz.erupt.upms.service.EruptUserService;
import xyz.erupt.upms.spi.RolePower;
import org.springframework.beans.factory.ObjectProvider;
import jakarta.persistence.EntityManager;

import java.lang.reflect.Type;
import java.util.*;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Field permissions from the roles' field rules (a {@link RolePower}'s), read afresh for every request: a rule guards
 * data, so one changed now holds for a user already signed in. A session that is not its user's
 * own (a share link's visitor) carries the rules it was handed instead.
 *
 * @author YuePeng
 * date 2026-12-05
 */
@Service
public class UpmsFieldPowerHandler implements FieldPowerHandler {

    static {
        FieldPowerInvoke.register(UpmsFieldPowerHandler.class);
    }

    private static final Type RULES = new TypeToken<Map<String, Map<String, Map<Scene, Access>>>>() {
    }.getType();

    @Resource
    private EruptSessionService sessionService;

    @Resource
    private EruptContextService eruptContextService;

    @Lazy
    @Resource
    private EruptUserService eruptUserService;

    @Resource
    private EruptDao eruptDao;

    @Resource
    private ObjectProvider<RolePower> rolePower;

    @Override
    @Transactional(readOnly = true)
    public Map<String, Map<Scene, Access>> restrict(String erupt) {
        return this.rules().getOrDefault(erupt, Collections.emptyMap());
    }

    // the rules of the session, worked out once a request
    @SuppressWarnings("unchecked")
    private Map<String, Map<String, Map<Scene, Access>>> rules() {
        String token = eruptContextService.getCurrentToken();
        if (null == token) return Collections.emptyMap();
        RequestAttributes request = RequestContextHolder.getRequestAttributes();
        Object cached = null == request ? null : request.getAttribute(SessionKey.FIELD_POWER, RequestAttributes.SCOPE_REQUEST);
        if (null != cached) return (Map<String, Map<String, Map<Scene, Access>>>) cached;
        Map<String, Map<String, Map<Scene, Access>>> rules = sessionService.get(SessionKey.FIELD_POWER + token, RULES);
        if (null == rules) {
            Long uid = eruptUserService.getCurrentUid();
            rules = null == uid ? new HashMap<>() : this.rules(eruptDao.getEntityManager(), uid);
        }
        if (null != request) request.setAttribute(SessionKey.FIELD_POWER, rules, RequestAttributes.SCOPE_REQUEST);
        return rules;
    }

    // hands a session rules of its own, in place of its user's
    public void storeRules(Map<String, Map<String, Map<Scene, Access>>> rules, String token, long minutes) {
        sessionService.put(SessionKey.FIELD_POWER + token, GsonFactory.getGson().toJson(rules), minutes, TimeUnit.MINUTES);
    }

    // the rules of a user, read through the given entity manager: the user's tenant's
    public Map<String, Map<String, Map<Scene, Access>>> rules(EntityManager em, Long uid) {
        RolePower power = rolePower.orderedStream().findFirst().orElse(null);
        return null == power ? new HashMap<>() : rules(em.find(EruptUser.class, uid), role -> power.fields(em, role));
    }

    /**
     * The fields a user may not fully use, by model, field and scene. Only the active roles that
     * open the model (hold a menu of it) have a say on it, or every active role for a model no
     * menu opens (a sub-table's): a role that never shows the model must not lock it for a user
     * another role shows it to. Among those, the most lenient wins scene by scene, so a scene
     * stays restricted only when every one of them restricts it, and an administrator is never
     * restricted.
     *
     * @param fields what a role restricts, by model, field and scene
     */
    public static Map<String, Map<String, Map<Scene, Access>>> rules(EruptUser user, Function<EruptRole, Map<String, Map<String, Map<Scene, Access>>>> fields) {
        Map<String, Map<String, Map<Scene, Access>>> rules = new HashMap<>();
        if (null == user || Boolean.TRUE.equals(user.getIsAdmin()) || null == user.getRoles()) return rules;
        List<EruptRole> roles = user.getRoles().stream().filter(it -> Boolean.TRUE.equals(it.getStatus())).toList();
        Map<EruptRole, Map<String, Map<String, Map<Scene, Access>>>> restricted = new IdentityHashMap<>();
        for (EruptRole role : roles) restricted.put(role, Optional.ofNullable(fields.apply(role)).orElse(Map.of()));
        Set<String> erupts = restricted.values().stream().flatMap(it -> it.keySet().stream()).collect(Collectors.toSet());
        for (String erupt : erupts) {
            List<EruptRole> say = roles.stream().filter(it -> opens(it, erupt)).toList();
            if (say.isEmpty()) say = roles;
            Map<String, Map<Scene, Access>> merged = null;
            for (EruptRole role : say) {
                Map<String, Map<Scene, Access>> own = restricted.get(role).getOrDefault(erupt, Map.of());
                if (null == merged) {
                    merged = new HashMap<>();
                    for (Map.Entry<String, Map<Scene, Access>> field : own.entrySet()) merged.put(field.getKey(), new EnumMap<>(field.getValue()));
                    continue;
                }
                // a scene this role leaves alone is open to the user; one it restricts less stays at its lesser restriction
                for (Map.Entry<String, Map<Scene, Access>> field : merged.entrySet()) {
                    Map<Scene, Access> other = own.getOrDefault(field.getKey(), Map.of());
                    field.getValue().replaceAll((scene, access) -> Access.lenient(access, other.get(scene)));
                    field.getValue().values().removeIf(Objects::isNull);
                }
                merged.values().removeIf(Map::isEmpty);
            }
            if (null != merged && !merged.isEmpty()) rules.put(erupt, merged);
        }
        return rules;
    }

    // a menu value may carry parameters after a "?", as the menu map at sign-in strips them
    public static boolean opens(EruptRole role, String erupt) {
        if (null == role.getMenus()) return false;
        for (EruptMenu menu : role.getMenus()) {
            if (null != menu.getValue() && erupt.equalsIgnoreCase(menu.getValue().split("\\?")[0])) return true;
        }
        return false;
    }

}
