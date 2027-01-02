package xyz.erupt.upms.vo;

import xyz.erupt.core.i18n.I18nTranslate;
import xyz.erupt.core.view.EruptBuildModel;
import xyz.erupt.core.widget.EruptWidget;

/**
 * A widget as the home page lists it.
 *
 * @param form the form its tiles are set up with, null for none
 * @param once without settings every tile of it would be the same: it is placed once
 * @param given not the user's to place: it is here for the tiles of it on the home page
 */
public record WidgetVo(String code, String name, String desc, String icon, String module, String group, EruptWidget.Kind kind, EruptWidget.Size size,
                       String menu, boolean preset, EruptBuildModel form, boolean once, boolean given) {

    public static WidgetVo of(EruptWidget<?> widget, EruptBuildModel form, boolean given) {
        return new WidgetVo(widget.code(), I18nTranslate.$translate(widget.name()), I18nTranslate.$translate(widget.desc()), widget.icon(), widget.module(), widget.group(),
                widget.kind(), widget.size(), widget.menu(), !given && widget.preset(), form, null == widget.config(), given);
    }

}
