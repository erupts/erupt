package xyz.erupt.upms.handler;

import jakarta.annotation.Resource;
import jakarta.persistence.Table;
import org.apache.commons.lang3.StringUtils;
import org.springframework.context.annotation.Lazy;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.context.request.RequestAttributes;
import org.springframework.web.context.request.RequestContextHolder;
import xyz.erupt.annotation.fun.RowPowerHandler;
import xyz.erupt.core.exception.EruptWebApiRuntimeException;
import xyz.erupt.core.i18n.I18nTranslate;
import xyz.erupt.core.invoke.RowPowerInvoke;
import xyz.erupt.core.service.EruptCoreService;
import xyz.erupt.core.util.ReflectUtil;
import xyz.erupt.core.view.EruptModel;
import xyz.erupt.jpa.dao.EruptDao;
import xyz.erupt.linq.lambda.LambdaSee;
import xyz.erupt.upms.looker.LookerOrg;
import xyz.erupt.upms.looker.LookerPostLevel;
import xyz.erupt.upms.looker.LookerSelf;
import xyz.erupt.upms.model.*;
import xyz.erupt.upms.spi.RolePower;
import xyz.erupt.upms.spi.RolePower.Scope;
import org.springframework.beans.factory.ObjectProvider;
import xyz.erupt.upms.service.EruptContextService;
import xyz.erupt.upms.service.EruptUserService;

import java.lang.reflect.Field;
import java.util.*;
import java.util.function.BiFunction;
import java.util.function.LongFunction;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * Row permissions from the roles' row rules (a {@link RolePower}'s), read afresh for every request. A role without a rule
 * on a model leaves it the reach its class gives it: the creator's own rows for a
 * {@link LookerSelf}, the organization's for a {@link LookerOrg}, the lower posts' for a
 * {@link LookerPostLevel}, every row otherwise.
 *
 * @author YuePeng
 * date 2026-12-06
 */
@Service
public class UpmsRowPowerHandler implements RowPowerHandler {

    static {
        RowPowerInvoke.register(UpmsRowPowerHandler.class);
    }

    private static final String CACHE = UpmsRowPowerHandler.class.getName();

    // what no row meets
    public static final String NONE = "1 = 0";

    private static final String USER = EruptUser.class.getSimpleName();

    private static final String ID = LambdaSee.field(EruptUser::getId);

    private static final String ORG = LambdaSee.field(EruptUser::getEruptOrg);

    private static final String POST = LambdaSee.field(EruptUser::getEruptPost);

    private static final String WEIGHT = LambdaSee.field(EruptPost::getWeight);

    private static final String PARENT = LambdaSee.field(EruptOrg::getParentOrg);

    private static final String CREATOR = LambdaSee.field(LookerOrg::getCreateUser);

    @Resource
    private EruptContextService eruptContextService;

    @Lazy
    @Resource
    private EruptUserService eruptUserService;

    @Resource
    private EruptDao eruptDao;

    @Resource
    private ObjectProvider<RolePower> rolePower;

    // worked out once a request for each model: a list asks for its rows, its count and its totals
    @Override
    @Transactional(readOnly = true)
    @SuppressWarnings("unchecked")
    public String condition(String erupt) {
        if (null == eruptContextService.getCurrentToken()) return null;
        RequestAttributes request = RequestContextHolder.getRequestAttributes();
        Map<String, Optional<String>> cache = null == request ? null : (Map<String, Optional<String>>) request.getAttribute(CACHE, RequestAttributes.SCOPE_REQUEST);
        if (null == cache) {
            cache = new HashMap<>();
            if (null != request) request.setAttribute(CACHE, cache, RequestAttributes.SCOPE_REQUEST);
        }
        Optional<String> condition = cache.get(erupt);
        if (null == condition) {
            Long uid = eruptUserService.getCurrentUid();
            EruptModel model = EruptCoreService.getErupt(erupt);
            RolePower power = rolePower.orderedStream().findFirst().orElse(null);
            condition = Optional.ofNullable(null == uid || null == model ? null : condition(eruptDao.getEntityManager().find(EruptUser.class, uid), model,
                    (role, name) -> null == power ? null : power.row(eruptDao.getEntityManager(), role, name), this::below));
            cache.put(erupt, condition);
        }
        return condition.orElse(null);
    }

    /**
     * The condition a model's rows meet to be a user's, null when every row is. The active roles
     * that open the model (hold a menu of it) have a say on it, or every active role for a model
     * no menu opens. Each gives the reach of its rule, or the model's own when it has none, and
     * the user reaches what any of them does. An administrator reaches every row.
     *
     * @param rules a role's rule on a model's rows, null when it has none
     * @param below an organization's id to the ids of it and every organization under it
     */
    public static String condition(EruptUser user, EruptModel model, BiFunction<EruptRole, String, RolePower.Row> rules, LongFunction<Collection<Long>> below) {
        if (null == user || Boolean.TRUE.equals(user.getIsAdmin())) return null;
        String erupt = model.getEruptName();
        List<EruptRole> roles = null == user.getRoles() ? List.of() : user.getRoles().stream().filter(it -> Boolean.TRUE.equals(it.getStatus())).toList();
        List<EruptRole> say = roles.stream().filter(it -> UpmsFieldPowerHandler.opens(it, erupt)).toList();
        if (say.isEmpty()) say = roles;
        Set<String> reach = new LinkedHashSet<>();
        // a user without a role still has the model's own reach
        if (say.isEmpty()) reach.add(builtin(user, model));
        for (EruptRole role : say) {
            RolePower.Row rule = rules.apply(role, erupt);
            reach.add(null == rule ? builtin(user, model) : ruled(user, model, rule, below));
        }
        if (reach.contains(null)) return null;
        if (reach.size() > 1) reach.remove(NONE);
        return reach.size() == 1 ? reach.iterator().next() : reach.stream().collect(Collectors.joining(" or ", "(", ")"));
    }

    // the reach of a rule: the rows of its scope that meet what it asks besides
    private static String ruled(EruptUser user, EruptModel model, RolePower.Row rule, LongFunction<Collection<Long>> below) {
        String scoped = scoped(user, model, rule, below), where = rule.where();
        if (StringUtils.isBlank(where) || NONE.equals(scoped)) return scoped;
        return null == scoped ? where : "(" + scoped + " and " + where + ")";
    }

    // the reach of a rule's scope; a rule whose owner field the model no longer has reaches nothing
    private static String scoped(EruptUser user, EruptModel model, RolePower.Row rule, LongFunction<Collection<Long>> below) {
        if (Scope.ALL == rule.scope()) return null;
        Field owner = owners(model).get(rule.owner());
        if (null == owner) return NONE;
        String id = model.getEruptName() + "." + owner.getName() + "." + ID;
        boolean ofUser = ofUser(owner);
        String self = id + " = " + user.getId();
        if (Scope.SELF == rule.scope()) return ofUser ? self : NONE;
        if (Scope.SELF_AND_SUBORDINATE == rule.scope()) {
            if (!ofUser) return NONE;
            // nobody is below a user without an organization or a post
            if (null == user.getEruptOrg() || null == user.getEruptPost() || null == user.getEruptPost().getWeight()) return self;
            return String.format("(%s or %s in (select u.%s from %s u where u.%s.%s = %s and u.%s.%s < %s))", self, id, ID, USER,
                    ORG, ID, user.getEruptOrg().getId(), POST, WEIGHT, user.getEruptPost().getWeight());
        }
        Set<Long> reach = orgs(user, rule, below);
        if (reach.isEmpty()) return NONE;
        String orgs = reach.stream().map(String::valueOf).collect(Collectors.joining(","));
        return ofUser ? String.format("%s in (select u.%s from %s u where u.%s.%s in (%s))", id, ID, USER, ORG, ID, orgs)
                : String.format("%s in (%s)", id, orgs);
    }

    // the organizations an organization rule reaches for the user
    private static Set<Long> orgs(EruptUser user, RolePower.Row rule, LongFunction<Collection<Long>> below) {
        Set<Long> orgs = new LinkedHashSet<>();
        if (Scope.CUSTOM_ORG == rule.scope()) {
            if (null != rule.orgs()) orgs.addAll(rule.orgs());
            return orgs;
        }
        if (null != user.getEruptOrg()) {
            Long org = user.getEruptOrg().getId();
            orgs.addAll(Scope.ORG == rule.scope() ? List.of(org) : below.apply(org));
        }
        if (Scope.ORG_AND_MANAGED == rule.scope()) {
            Stream.of(user.getHeadOrg(), user.getDivisionOrg()).filter(Objects::nonNull).flatMap(Collection::stream)
                    .filter(Objects::nonNull).forEach(it -> orgs.addAll(below.apply(it)));
        }
        return orgs;
    }

    // the reach a model's class gives it
    private static String builtin(EruptUser user, EruptModel model) {
        Class<?> clazz = model.getClazz();
        if (null == clazz) return null;
        String creator = model.getEruptName() + "." + CREATOR + ".";
        if (LookerSelf.class.isAssignableFrom(clazz)) return creator + ID + " = " + user.getId();
        if (LookerOrg.class.isAssignableFrom(clazz)) {
            if (null == user.getEruptOrg()) throw new EruptWebApiRuntimeException(user.getName() + " " + I18nTranslate.$translate("upms.no_bind_org"));
            return creator + ORG + "." + ID + " = " + user.getEruptOrg().getId();
        }
        if (LookerPostLevel.class.isAssignableFrom(clazz)) {
            if (null == user.getEruptOrg() || null == user.getEruptPost()) {
                throw new EruptWebApiRuntimeException(user.getName() + " " + I18nTranslate.$translate("upms.no_bind_post"));
            }
            return "(" + creator + ID + " = " + user.getId() + " or " + creator + ORG + "." + ID + " = " + user.getEruptOrg().getId()
                    + " and " + creator + POST + "." + WEIGHT + " < " + user.getEruptPost().getWeight() + ")";
        }
        return null;
    }

    // the fields that can say whose a row is: a to-one reference to a user or to an organization, by name
    public static Map<String, Field> owners(EruptModel model) {
        Map<String, Field> owners = new LinkedHashMap<>();
        if (null == model.getClazz() || model.isRemote()) return owners;
        ReflectUtil.findClassAllFields(model.getClazz(), field -> {
            if (ofUser(field) || EruptOrg.class.isAssignableFrom(field.getType())) owners.putIfAbsent(field.getName(), field);
        });
        return owners;
    }

    // a user is read through several classes, all of the users' table
    public static boolean ofUser(Field field) {
        Table table = field.getType().getAnnotation(Table.class);
        return null != table && EruptUser.class.getAnnotation(Table.class).name().equals(table.name());
    }

    // an organization and every one under it
    public Collection<Long> below(long org) {
        Map<Long, List<Long>> children = new HashMap<>();
        List<Object[]> rows = eruptDao.getEntityManager().createQuery(String.format("select o.%s, p.%s from %s o left join o.%s p",
                ID, ID, EruptOrg.class.getSimpleName(), PARENT), Object[].class).getResultList();
        for (Object[] row : rows) {
            if (null != row[1]) children.computeIfAbsent((Long) row[1], it -> new ArrayList<>()).add((Long) row[0]);
        }
        Set<Long> below = new LinkedHashSet<>();
        Deque<Long> todo = new ArrayDeque<>(List.of(org));
        while (!todo.isEmpty()) {
            Long one = todo.pop();
            if (below.add(one)) todo.addAll(children.getOrDefault(one, List.of()));
        }
        return below;
    }

}
