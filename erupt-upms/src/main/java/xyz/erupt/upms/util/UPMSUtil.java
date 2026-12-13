package xyz.erupt.upms.util;

import xyz.erupt.upms.enums.EruptFunPermissions;

/**
 * @author YuePeng
 * date 2022/1/15 00:21
 */
public class UPMSUtil {

    public static String getEruptFunPermissionsCode(String eruptName, EruptFunPermissions eruptFunPermissions) {
        return eruptName(eruptName) + "@" + eruptFunPermissions.name();
    }

    // the model a menu value opens: everything after a "?" is a parameter, as in "VisTask?vis=board"
    public static String eruptName(String menuValue) {
        return null == menuValue ? null : menuValue.split("\\?")[0];
    }

}
