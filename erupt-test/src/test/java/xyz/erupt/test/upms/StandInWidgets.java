package xyz.erupt.test.upms;

import org.springframework.stereotype.Component;
import xyz.erupt.core.widget.EruptWidget;
import xyz.erupt.core.widget.EruptWidgetProvider;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Offers the widgets a test puts into it.
 */
@Component
public class StandInWidgets implements EruptWidgetProvider {

    static final List<Made> OFFERED = new CopyOnWriteArrayList<>();

    @Override
    public List<Made> widgets() {
        return OFFERED;
    }

    record Made(String code, String menu) implements EruptWidget<Void> {

        @Override
        public String name() {
            return code;
        }

        @Override
        public Kind kind() {
            return Kind.MODULE;
        }

        @Override
        public Object data() {
            return code;
        }

    }

}
