package xyz.erupt.feedback;

import jakarta.annotation.PostConstruct;
import jakarta.annotation.Resource;
import org.springframework.boot.autoconfigure.domain.EntityScan;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.context.annotation.Configuration;
import xyz.erupt.core.annotation.EruptScan;
import xyz.erupt.core.module.EruptModule;
import xyz.erupt.core.module.EruptModuleInvoke;
import xyz.erupt.core.module.MetaMenu;
import xyz.erupt.core.module.ModuleGroup;
import xyz.erupt.core.module.ModuleInfo;
import xyz.erupt.feedback.model.EruptFeedback;
import xyz.erupt.upms.EruptUpmsAutoConfiguration;
import xyz.erupt.core.constant.MenuTypeEnum;
import xyz.erupt.upms.prop.EruptAppProp;

import java.util.ArrayList;
import java.util.List;

/**
 * Feedback on the admin UI: point at elements of a page, say what is wrong with them. Each
 * element is kept with what erupt knows of it (model, field, view, panel of the edit dialog), so
 * the one who handles it knows which annotation to change. Opt-in by adding this module; the
 * frontend reads the {@link #ERUPT_FEEDBACK} property to show its entry to those who may submit.
 */
@Configuration
@ComponentScan
@EruptScan
@EntityScan
public class EruptFeedbackAutoConfiguration implements EruptModule {

    static {
        EruptModuleInvoke.addEruptModule(EruptFeedbackAutoConfiguration.class);
    }

    public static final String ERUPT_FEEDBACK = "erupt-feedback";

    // the permission to write feedback, a button under the feedback table granted per role
    public static final String SUBMIT = "erupt-feedback-submit";

    @Resource
    private EruptAppProp eruptAppProp;

    @PostConstruct
    public void post() {
        eruptAppProp.registerProp(ERUPT_FEEDBACK, true);
    }

    @Override
    public ModuleInfo info() {
        return ModuleInfo.builder().name(ERUPT_FEEDBACK).group(ModuleGroup.PLATFORM)
                .description("Feedback on elements of the admin UI")
                .docs(ModuleInfo.eruptDocs("modules/erupt-feedback")).build();
    }

    @Override
    public List<MetaMenu> initMenus() {
        List<MetaMenu> menus = new ArrayList<>();
        MetaMenu audit = EruptUpmsAutoConfiguration.auditMenu();
        menus.add(audit);
        MetaMenu table = MetaMenu.createEruptClassMenu(EruptFeedback.class, audit, 60);
        menus.add(table);
        menus.add(MetaMenu.createSimpleMenu(SUBMIT, "Submit Feedback", SUBMIT, table, 10, MenuTypeEnum.BUTTON.getCode()));
        return menus;
    }

}
