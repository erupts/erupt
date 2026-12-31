package xyz.erupt.upms.widget;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import xyz.erupt.core.widget.EruptWidget;

/**
 * What the classic welcome page showed, one tile each; the codes are the ones erupt-web draws.
 */
@Configuration
public class ShellWidgets {

    @Bean
    public EruptWidget<Void> greetingWidget() {
        return new ShellWidget("upms.greeting", "home.widget.greeting", "home.widget.desc.greeting", "fa fa-hand-peace-o", new EruptWidget.Size(24, 2, 12, 2, EruptWidget.Resize.WIDTH), 0);
    }

    @Bean
    public EruptWidget<Void> menusWidget() {
        return new ShellWidget("upms.menus", "home.menus", "home.widget.desc.menus", "fa fa-th-large", EruptWidget.Size.fixed(6, 2), 11);
    }

    @Bean
    public EruptWidget<Void> securityWidget() {
        return new ShellWidget("upms.security", "home.security", "home.widget.desc.security", "fa fa-shield", EruptWidget.Size.fixed(6, 2), 13);
    }

    @Bean
    public EruptWidget<Void> shortcutsWidget() {
        return new ShellWidget("upms.shortcuts", "home.recent", "home.none", "fa fa-thumb-tack", new EruptWidget.Size(8, 5, 6, 3), 20);
    }

    @Bean
    public EruptWidget<Void> recentWidget() {
        return new ShellWidget("upms.recent", "home.opened", "home.opened_none", "fa fa-history", new EruptWidget.Size(8, 5, 6, 3), 21);
    }

}
