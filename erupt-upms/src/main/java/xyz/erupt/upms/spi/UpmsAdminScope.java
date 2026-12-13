package xyz.erupt.upms.spi;

import xyz.erupt.upms.model.EruptUser;

import java.util.Set;

/**
 * How far an administrator who is not the super administrator reaches in user management: the
 * organizations whose users they manage and the roles they may hand out. Without a bean of this
 * type, or where a bean answers null, nothing narrows them, as before. erupt-upms enforces the
 * answer on the user list, the user form and its saves, and the role list and its member tab.
 *
 * @author YuePeng
 * date 2026-12-10
 */
public interface UpmsAdminScope {

    /**
     * @return the ids of the organizations whose users the administrator manages, each one named
     * (an organization below one is listed too); null when nothing narrows them
     */
    Set<Long> orgs(EruptUser admin);

    /**
     * @return the ids of the roles the administrator may give or take away; null when nothing narrows them
     */
    Set<Long> roles(EruptUser admin);

}
