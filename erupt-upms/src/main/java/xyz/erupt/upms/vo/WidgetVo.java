package xyz.erupt.upms.vo;

import xyz.erupt.core.i18n.I18nTranslate;
import xyz.erupt.core.view.EruptBuildModel;
import xyz.erupt.core.widget.EruptWidget;

/**
 * A widget as the home page lists it.
 *
 * @param form the form its tiles are set up with, null for none
 * @param once without settings every tile of it would be the same: it is placed once
 */
public record WidgetVo(String code, String name, String desc, String icon, String module, String group, EruptWidget.Kind kind, EruptWidget.Size size,
                       String menu, int refresh, boolean preset, EruptBuildModel form, boolean once) {

    public static WidgetVo of(EruptWidget<?> widget, EruptBuildModel form) {
        return new WidgetVo(widget.code(), I18nTranslate.$translate(widget.name()), I18nTranslate.$translate(widget.desc()), widget.icon(), widget.module(), widget.group(),
                widget.kind(), widget.size(), widget.menu(), widget.refresh(), widget.preset(), form, null == widget.config());
    }

}
