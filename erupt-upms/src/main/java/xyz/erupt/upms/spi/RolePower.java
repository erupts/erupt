package xyz.erupt.upms.spi;

import jakarta.persistence.EntityManager;
import xyz.erupt.annotation.fun.FieldPowerHandler.Access;
import xyz.erupt.annotation.fun.FieldPowerHandler.Scene;
import xyz.erupt.upms.model.EruptRole;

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
        SELF, ORG, ORG_AND_SUB, ALL
    }

    /**
     * @param owner the model's field that says whose a row is: a to-one reference to a user or to an organization
     */
    record Row(Scope scope, String owner) {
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
