package xyz.erupt.upms.spi;

import jakarta.persistence.EntityManager;
import xyz.erupt.annotation.fun.FieldPowerHandler.Access;
import xyz.erupt.annotation.fun.FieldPowerHandler.Scene;
import xyz.erupt.upms.model.EruptRole;

import java.util.Collection;
import java.util.List;
import java.util.Map;

/**
 * Where a role's field and row rules come from. erupt-upms keeps no rule of its own: without a
 * bean of this type every field is open and a model's rows keep the reach its class gives them.
 * How the rules of a user's roles meet (the most lenient field access, the widest row reach, the
 * roles that have a say) stays with erupt-upms; a bean only says what one role restricts.
 *
 * @author YuePeng
 * date 2026-12-06
 */
public interface RolePower {

    // whose rows a role's users reach, by the row's owner field
    enum Scope {
        // the user's own
        SELF,
        // the user's own and those of the users of the same organization on a post of lower weight
        SELF_AND_SUBORDINATE,
        // the user's organization
        ORG,
        // the user's organization and every one under it
        ORG_AND_SUB,
        // ORG_AND_SUB, and the organizations the user heads or supervises with every one under them
        ORG_AND_MANAGED,
        // the organizations the rule names, wherever the user belongs
        CUSTOM_ORG,
        ALL
    }

    /**
     * @param owner the model's field that says whose a row is: a to-one reference to a user or to an organization
     * @param orgs  the organizations a CUSTOM_ORG rule names
     * @param where what the rows have to meet besides, as an HQL condition under the model's name: the rule reaches the
     *              rows of its scope that meet it; null: all of them. Written by the bean, never out of what a user typed
     */
    record Row(Scope scope, String owner, Collection<Long> orgs, String where) {

        public Row(Scope scope, String owner) {
            this(scope, owner, List.of());
        }

        public Row(Scope scope, String owner, Collection<Long> orgs) {
            this(scope, owner, orgs, null);
        }

    }

    /**
     * @param em reads under the tenant the role belongs to
     * @return the fields the role restricts, by model, field and scene; a field or a scene left out is open
     */
    default Map<String, Map<String, Map<Scene, Access>>> fields(EntityManager em, EruptRole role) {
        return Map.of();
    }

    /**
     * @return the role's rule on the model's rows; null: the role leaves the model the reach its class gives it
     */
    default Row row(EntityManager em, EruptRole role, String erupt) {
        return null;
    }

}
