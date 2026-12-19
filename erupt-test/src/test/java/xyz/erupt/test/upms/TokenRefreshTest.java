package xyz.erupt.test.upms;

import jakarta.annotation.Resource;
import org.junit.jupiter.api.Test;
import xyz.erupt.test.EruptApplicationTests;
import xyz.erupt.upms.constant.SessionKey;
import xyz.erupt.upms.service.EruptSessionService;
import xyz.erupt.upms.service.EruptTokenService;

import java.util.UUID;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Sliding session expiry: a session is restored to the length it was granted only once
 * less than half of it is left, and a key the session never wrote is not an error.
 */
public class TokenRefreshTest extends EruptApplicationTests {

    @Resource
    private EruptTokenService eruptTokenService;

    @Resource
    private EruptSessionService sessionService;

    @Test
    public void refreshRestoresTheGrantedLengthOnlyPastHalf() {
        String token = UUID.randomUUID().toString();
        sessionService.put(SessionKey.TOKEN_TTL + token, "10", 10, TimeUnit.MINUTES);
        try {
            // more than half left: untouched (FIELD_POWER was never written, which must not throw)
            sessionService.put(SessionKey.TOKEN_OLINE + token, "erupt", 8, TimeUnit.MINUTES);
            eruptTokenService.refreshToken(token);
            assertTrue(sessionService.getExpire(SessionKey.TOKEN_OLINE + token) <= TimeUnit.MINUTES.toMillis(8));

            // less than half left: back to the 10 minutes it was granted, not the default session length
            sessionService.put(SessionKey.TOKEN_OLINE + token, "erupt", 3, TimeUnit.MINUTES);
            eruptTokenService.refreshToken(token);
            long left = sessionService.getExpire(SessionKey.TOKEN_OLINE + token);
            assertTrue(left > TimeUnit.MINUTES.toMillis(9) && left <= TimeUnit.MINUTES.toMillis(10), "left " + left);
            assertNull(sessionService.getExpire(SessionKey.FIELD_POWER + token), "a missing key stays missing");
        } finally {
            eruptTokenService.logoutToken("erupt", token);
        }
    }
}
