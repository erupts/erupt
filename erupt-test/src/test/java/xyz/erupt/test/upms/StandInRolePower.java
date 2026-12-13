package xyz.erupt.test.upms;

import jakarta.persistence.EntityManager;
import org.springframework.stereotype.Component;
import xyz.erupt.upms.model.EruptRole;
import xyz.erupt.upms.spi.RolePower;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * The row rules a test hands its roles, for {@link RowPowerTest}: erupt-upms keeps none of its own.
 * It lives in the one application context every test shares and rules nothing unless a test says so.
 */
@Component
public class StandInRolePower implements RolePower {

    // "role id#erupt" to the role's rule on the model
    static final Map<String, Row> ROWS = new ConcurrentHashMap<>();

    @Override
    public Row row(EntityManager em, EruptRole role, String erupt) {
        return ROWS.get(role.getId() + "#" + erupt);
    }

}
