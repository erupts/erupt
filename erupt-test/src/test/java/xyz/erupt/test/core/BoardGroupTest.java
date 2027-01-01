package xyz.erupt.test.core;

import jakarta.annotation.Resource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.annotation.Transactional;
import xyz.erupt.core.context.MetaContext;
import xyz.erupt.core.context.MetaErupt;
import xyz.erupt.core.context.MetaUser;
import xyz.erupt.core.controller.vis.EruptBoardController;
import xyz.erupt.core.controller.vis.EruptBoardController.VisBoardGroupCommand;
import xyz.erupt.jpa.dao.EruptDao;
import xyz.erupt.test.EruptApplicationTests;
import xyz.erupt.test.model.erupt.BoardModel;
import xyz.erupt.test.model.erupt.BoardModel.Stage;

import static org.junit.jupiter.api.Assertions.*;

/**
 * A card moved on a board: the column and the swimlane come as the text of an option, whatever the field's type.
 */
@Transactional
class BoardGroupTest extends EruptApplicationTests {

    private static final String ERUPT = BoardModel.class.getSimpleName();

    @Resource
    private EruptBoardController eruptBoardController;

    @Resource
    private EruptDao eruptDao;

    private BoardModel card;

    @BeforeEach
    void user() {
        MetaContext.register(new MetaUser(1L, "admin", "admin"));
        MetaContext.register(new MetaErupt(ERUPT, ERUPT));
        card = new BoardModel();
        card.setStage(Stage.TODO);
        eruptDao.persist(card);
        eruptDao.flush();
    }

    @AfterEach
    void clear() {
        MetaContext.remove();
    }

    private void move(String vis, Object group, Object swimlane) {
        VisBoardGroupCommand command = new VisBoardGroupCommand();
        command.setVisCode(vis);
        command.setPk(card.getId());
        command.setGroupValue(group);
        command.setSwimlaneValue(swimlane);
        command.setSwimlaneChanged(true);
        assertTrue(eruptBoardController.updateGroup(ERUPT, command).isSuccess());
        eruptDao.flush();
        eruptDao.getEntityManager().clear();
        card = eruptDao.find(BoardModel.class, card.getId());
    }

    @Test
    void anEnumAndANumber() {
        move(BoardModel.BY_STAGE, Stage.DONE.name(), "2");
        assertEquals(Stage.DONE, card.getStage());
        assertEquals(2, card.getPriority());
        move(BoardModel.BY_STAGE, null, 3);
        assertNull(card.getStage(), "the column of the cards without a value");
        assertEquals(3, card.getPriority());
    }

    @Test
    void aTextAndALong() {
        move(BoardModel.BY_LABEL, "1", "4");
        assertEquals("1", card.getLabel(), "a text that reads as a number stays a text");
        assertEquals(4L, card.getPoints());
    }

}
