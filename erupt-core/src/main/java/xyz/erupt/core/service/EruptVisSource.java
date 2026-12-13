package xyz.erupt.core.service;

import xyz.erupt.annotation.Vis;
import xyz.erupt.core.view.EruptModel;

/**
 * A source of views beyond the {@code @Vis} a model declares, such as the layouts users save
 * over a table (erupt-upms). The writes made from a view (a card moved on a board, an event
 * moved on a calendar, a bar moved on a gantt) find their view through {@link EruptVisService},
 * which asks every bean of this type once the model's own views did not answer.
 *
 * @author YuePeng
 * date 2026/12/04
 */
public interface EruptVisSource {

    /**
     * @return the view the code names on this model, or null when the code is not one of this source's
     */
    Vis find(EruptModel eruptModel, String code);

}
