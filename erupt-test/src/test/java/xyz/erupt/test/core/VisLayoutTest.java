package xyz.erupt.test.core;

import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;
import xyz.erupt.annotation.Vis;
import xyz.erupt.annotation.vis.CalendarView;
import xyz.erupt.annotation.vis.CardView;
import xyz.erupt.core.exception.EruptWebApiRuntimeException;
import xyz.erupt.core.service.EruptCoreService;
import xyz.erupt.core.util.VisLayout;
import xyz.erupt.core.view.EruptModel;
import xyz.erupt.test.EruptApplicationTests;
import xyz.erupt.test.model.erupt.ViewLayoutModel;

import static org.junit.jupiter.api.Assertions.*;

/**
 * A layout drawn by a user becomes a view only over fields the user can read, and writes back
 * only fields the edit form lets them change.
 */
class VisLayoutTest extends EruptApplicationTests {

    private Vis resolve(String layout) {
        EruptModel eruptModel = EruptCoreService.getErupt(ViewLayoutModel.class.getSimpleName());
        return VisLayout.resolve(eruptModel, JsonParser.parseString(layout), "view.1", "Mine");
    }

    private void refused(String layout) {
        assertThrows(EruptWebApiRuntimeException.class, () -> resolve(layout), layout);
    }

    @Test
    void layoutsBecomeViews() {
        Vis calendar = resolve("{\"type\":\"CALENDAR\",\"calendarView\":{\"dateField\":\"day\",\"mode\":\"WEEK\"}}");
        assertEquals(Vis.Type.CALENDAR, calendar.type());
        assertEquals("day", calendar.calendarView().dateField());
        assertEquals("", calendar.calendarView().endDateField(), "an absent member keeps its default");
        assertEquals(CalendarView.Mode.WEEK, calendar.calendarView().mode());
        assertEquals("view.1", calendar.code());
        assertEquals("Mine", calendar.title());
        Vis card = resolve("{\"type\":\"CARD\",\"cardView\":{\"coverField\":\"code\",\"layout\":\"MASONRY\"}}");
        assertEquals(CardView.Layout.MASONRY, card.cardView().layout());
        assertEquals("code", card.cardView().coverField(), "a read-only field may be shown");
        assertEquals(Vis.Type.SHEET, resolve("{\"type\":\"SHEET\"}").type());
        assertTrue(resolve("{\"type\":\"TIMELINE\",\"timelineView\":{\"dateField\":\"day\",\"descending\":false}}")
                .timelineView().dateField().equals("day"));
    }

    @Test
    void illegalLayoutsAreRefused() {
        refused("[]");
        refused("{}");
        refused("{\"type\":\"TPL\"}");
        refused("{\"type\":\"CUBE\"}");
        refused("{\"type\":\"BOARD\"}");
        refused("{\"type\":\"BOARD\",\"boardView\":{\"groupField\":\"\"}}");
        refused("{\"type\":\"BOARD\",\"boardView\":\"status\"}");
        refused("{\"type\":\"BOARD\",\"boardView\":{\"groupField\":\"secret\"}}");
        refused("{\"type\":\"BOARD\",\"boardView\":{\"groupField\":\"code\"}}");
        refused("{\"type\":\"BOARD\",\"boardView\":{\"groupField\":\"nope\"}}");
        refused("{\"type\":\"BOARD\",\"boardView\":{\"groupField\":\"status\",\"wipLimit\":5000}}");
        refused("{\"type\":\"BOARD\",\"boardView\":{\"groupField\":\"status\",\"wipLimit\":1.5}}");
        refused("{\"type\":\"BOARD\",\"boardView\":{\"groupField\":\"status\",\"unknown\":1}}");
        refused("{\"type\":\"CALENDAR\",\"calendarView\":{\"dateField\":\"day\",\"mode\":\"DECADE\"}}");
        refused("{\"type\":\"CALENDAR\",\"calendarView\":{\"dateField\":{\"x\":1}}}");
        refused("{\"type\":\"GANTT\",\"ganttView\":{\"startDateField\":\"day\",\"endDateField\":\"day\",\"dependencyField\":\"name\"}}");
        refused("{\"type\":\"GANTT\",\"ganttView\":{\"startDateField\":\"day\",\"endDateField\":\"code\"}}");
    }

}
