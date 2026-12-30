package xyz.erupt.test.upms;

import org.springframework.stereotype.Component;
import xyz.erupt.upms.model.EruptUser;
import xyz.erupt.upms.spi.UpmsAdminScope;

import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * The organizations a test hands an administrator, for {@link UserWithoutOrgTest}. It lives in the one application
 * context every test shares and narrows nobody unless a test says so.
 */
@Component
public class StandInAdminScope implements UpmsAdminScope {

    // the administrator's id to the ids of the organizations they manage
    static final Map<Long, Set<Long>> ORGS = new ConcurrentHashMap<>();

    @Override
    public Set<Long> orgs(EruptUser admin) {
        return ORGS.get(admin.getId());
    }

    @Override
    public Set<Long> roles(EruptUser admin) {
        return null;
    }

}
