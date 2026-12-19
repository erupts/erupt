package xyz.erupt.upms.service;

import com.google.gson.reflect.TypeToken;
import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import xyz.erupt.core.config.GsonFactory;
import xyz.erupt.core.constant.MenuStatus;
import xyz.erupt.core.i18n.I18nTranslate;
import xyz.erupt.core.module.MetaMenu;
import xyz.erupt.core.module.MetaUserinfo;
import xyz.erupt.core.module.ModuleGroup;
import xyz.erupt.core.util.EruptSpringUtil;
import xyz.erupt.upms.constant.SessionKey;
import xyz.erupt.upms.model.EruptMenu;
import xyz.erupt.upms.model.EruptUser;
import xyz.erupt.upms.vo.EruptMenuVo;

import java.util.*;
import java.util.concurrent.TimeUnit;

/**
 * @author YuePeng
 * date 2024/10/7 16:01
 */
@Service
@Slf4j
public class EruptTokenService {

    @Resource
    private EruptUpmsSettings eruptUpmsSettings;

    @Resource
    private EruptSessionService eruptSessionService;

    @Resource
    private EruptModuleCenterService moduleCenterService;

    public void loginToken(MetaUserinfo metaUserinfo, List<MetaMenu> metaMenus, String token, Integer tokenExpire) {
        // Map<String, EruptMenu>
        Map<String, Object> eruptMenuMap = new HashMap<>();
        List<EruptMenuVo> eruptMenuVos = new ArrayList<>();
        metaMenus.stream().sorted(Comparator.comparing(MetaMenu::getSort, Comparator.nullsFirst(Integer::compareTo))).forEach(menu -> {
            if (menu.getStatus() != MenuStatus.DISABLE) {
                if (null != menu.getValue()) {
                    // According to the URL rules, everything after the "?" is a parameter, such as "eruptTest?code=test". Remove the parameter "code=test"
                    eruptMenuMap.put(menu.getValue().toLowerCase().split("\\?")[0], EruptMenu.fromMetaMenu(menu));
                }
                if (menu.getStatus() == MenuStatus.OPEN) {
                    EruptMenuVo vo = EruptMenuVo.fromMetaMenu(menu);
                    if (null == menu.getParentMenu()) {
                        // the platform's own menus sit in the untitled section above the groups:
                        // only a titled group goes out, cached by its title and translated on read
                        Optional.ofNullable(moduleCenterService.groupOf(menu.getCode()))
                                .filter(group -> !ModuleGroup.PLATFORM.equals(group))
                                .ifPresent(group -> vo.setGroup(group.getTitle()));
                    }
                    eruptMenuVos.add(vo);
                }
            }
        });
        // multi 1 minutes criteria value
        tokenExpire -= 1;
        eruptSessionService.putMap(SessionKey.MENU_VALUE_MAP + token, eruptMenuMap, tokenExpire, TimeUnit.MINUTES);
        eruptSessionService.put(SessionKey.MENU_VIEW + token, GsonFactory.getGson().toJson(eruptMenuVos), tokenExpire, TimeUnit.MINUTES);
        eruptSessionService.put(SessionKey.USER_INFO + token, GsonFactory.getGson().toJson(metaUserinfo), tokenExpire, TimeUnit.MINUTES);
        eruptSessionService.put(SessionKey.TOKEN_OLINE + token, metaUserinfo.getAccount(), tokenExpire, TimeUnit.MINUTES);
        eruptSessionService.put(SessionKey.TOKEN_TTL + token, String.valueOf(tokenExpire), tokenExpire, TimeUnit.MINUTES);
    }

    // Sliding expiry: once less than half the granted length is left, restore the session's keys to that length.
    // One TTL lookup per request instead of an EXPIRE per key, and a token keeps the length it was issued with
    public void refreshToken(String token) {
        Long left = eruptSessionService.getExpire(SessionKey.TOKEN_OLINE + token);
        if (null == left || left < 0) return;
        Object ttl = eruptSessionService.get(SessionKey.TOKEN_TTL + token);
        // sessions minted before TOKEN_TTL existed fall back to the default length
        long minutes = null == ttl ? eruptUpmsSettings.sessionMinutes() - 1 : Long.parseLong(ttl.toString());
        if (left > TimeUnit.MINUTES.toMillis(minutes) / 2) return;
        for (String uk : SessionKey.USER_KEY_GROUP) eruptSessionService.expire(uk + token, minutes, TimeUnit.MINUTES);
    }

    // Menu view cached at login for the given token, with names translated; null if the session is gone
    public List<EruptMenuVo> menuView(String token) {
        List<EruptMenuVo> menus = eruptSessionService.get(SessionKey.MENU_VIEW + token, new TypeToken<List<EruptMenuVo>>() {
        }.getType());
        if (null != menus) menus.forEach(it -> {
            it.setName(I18nTranslate.$translate(it.getName()));
            if (null != it.getGroup()) it.setGroup(I18nTranslate.$translate(it.getGroup()));
        });
        return menus;
    }

    // The session keeps a copy of the user's display name: keep it in step with a profile change
    public void renameUser(String token, String username) {
        MetaUserinfo metaUserinfo = eruptSessionService.get(SessionKey.USER_INFO + token, MetaUserinfo.class);
        if (null == metaUserinfo) return;
        metaUserinfo.setUsername(username);
        eruptSessionService.put(SessionKey.USER_INFO + token, GsonFactory.getGson().toJson(metaUserinfo), eruptUpmsSettings.sessionMinutes() - 1, TimeUnit.MINUTES);
    }

    public boolean tokenExist(String token) {
        return eruptSessionService.exist(SessionKey.TOKEN_OLINE + token);
    }

    public void loginToken(EruptUser eruptUser, String token, Integer tokenExpire) {
        List<MetaMenu> metaMenus = new ArrayList<>();
        List<EruptMenu> eruptMenus = EruptSpringUtil.getBean(EruptMenuService.class).getUserAllMenu(eruptUser);
        eruptMenus.forEach(menu -> metaMenus.add(menu.toMetaMenu()));
        this.loginToken(eruptUser.toMetaUser(), metaMenus, token, tokenExpire);
    }

    public void loginToken(EruptUser eruptUser, String token) {
        this.loginToken(eruptUser, token, eruptUpmsSettings.sessionMinutes());
    }

    public void logoutToken(String name, String token) {
        for (String uk : SessionKey.USER_KEY_GROUP) eruptSessionService.remove(uk + token);
        log.info("logout erupt-token: {} → {}", name, token);
    }

    /**
     * End every live session of an account except keepToken (null to end them all).
     * Used when a credential changes: the session that changed it stays, the rest go.
     * Sessions are found by scanning the token keys, whose value is the account, which is
     * the same scan the online user list performs.
     */
    public int logoutOtherTokens(String account, String keepToken) {
        int count = 0;
        for (String key : eruptSessionService.keys(SessionKey.TOKEN_OLINE)) {
            String token = key.substring(SessionKey.TOKEN_OLINE.length());
            if (token.equals(keepToken)) continue;
            Object owner = eruptSessionService.get(key);
            if (null != owner && account.equals(owner.toString())) {
                this.logoutToken(account, token);
                count++;
            }
        }
        return count;
    }

    /**
     * End every live session of a user, found by the user id each session keeps (ids are unique
     * across tenants, accounts are not). Used when what a user may reach shrinks behind their back
     * (a role taken away): the menus a session cached at sign-in would otherwise outlive it.
     */
    public int logoutUser(Long uid) {
        int count = 0;
        for (String key : eruptSessionService.keys(SessionKey.TOKEN_OLINE)) {
            String token = key.substring(SessionKey.TOKEN_OLINE.length());
            MetaUserinfo userinfo = eruptSessionService.get(SessionKey.USER_INFO + token, MetaUserinfo.class);
            if (null != userinfo && Objects.equals(uid, userinfo.getId())) {
                this.logoutToken(userinfo.getAccount(), token);
                count++;
            }
        }
        return count;
    }

}
