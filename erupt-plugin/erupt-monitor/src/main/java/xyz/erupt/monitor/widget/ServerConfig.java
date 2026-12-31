package xyz.erupt.monitor.widget;

import lombok.Getter;
import lombok.Setter;
import xyz.erupt.annotation.Erupt;
import xyz.erupt.annotation.EruptField;
import xyz.erupt.annotation.EruptI18n;
import xyz.erupt.annotation.sub_field.Edit;
import xyz.erupt.jpa.model.BaseModel;

import java.util.EnumSet;
import java.util.Set;

/**
 * What a server tile shows ({@link ServerWidget}).
 *
 * @author YuePeng
 * date 2026/12/31
 */
@Erupt(name = "Service Monitoring")
@EruptI18n
@Getter
@Setter
public class ServerConfig extends BaseModel {

    @EruptField(edit = @Edit(title = "Shown", notNull = true))
    private Set<Usage> shown = EnumSet.allOf(Usage.class);

    // options are labelled by name, a row of the i18n sheet each
    public enum Usage {CPU, MEMORY, JVM}

}
