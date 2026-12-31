package xyz.erupt.core.widget;

import java.util.List;

/**
 * Offers widgets that are not known when the application is written: one for each of what users keep. Register by
 * declaring the implementation a Spring bean. It is asked at every request, so what is made or deleted meanwhile
 * comes and goes by itself.
 *
 * @author YuePeng
 */
public interface EruptWidgetProvider {

    List<? extends EruptWidget<?>> widgets();

}
