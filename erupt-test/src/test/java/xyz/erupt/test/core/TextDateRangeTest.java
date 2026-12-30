package xyz.erupt.test.core;

import jakarta.annotation.Resource;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.annotation.Transactional;
import xyz.erupt.annotation.config.QueryExpression;
import xyz.erupt.annotation.query.Condition;
import xyz.erupt.core.query.EruptQuery;
import xyz.erupt.core.service.EruptCoreService;
import xyz.erupt.jpa.dao.EruptJpaDao;
import xyz.erupt.linq.lambda.LambdaSee;
import xyz.erupt.linq.lambda.SFunction;
import xyz.erupt.test.EruptApplicationTests;
import xyz.erupt.test.model.edit.DateModel;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * A date kept as text is compared as text, while the page sends the ends of a range as full dates and times:
 * the first day, week, month or year of the range must be found as well.
 */
@Transactional
public class TextDateRangeTest extends EruptApplicationTests {

    @Resource
    private EruptJpaDao eruptJpaDao;

    @Test
    void bothEndsAreInTheRange() {
        // 2027-01-01 still belongs to ISO week 53 of 2026
        DateModel model = new DateModel();
        model.setDate("2027-01-01");
        model.setDateTime("2027-01-01T10:00:00.000");
        model.setWeek("2026-53");
        model.setMonth("2027-01");
        model.setYear("2027");
        eruptDao.persist(model);
        for (SFunction<DateModel, ?> field : List.<SFunction<DateModel, ?>>of(DateModel::getDate, DateModel::getDateTime, DateModel::getWeek, DateModel::getMonth, DateModel::getYear)) {
            String name = LambdaSee.field(field);
            assertEquals(1, this.count(name, "2027-01-01", "2027-01-01"), name);
            assertEquals(1, this.count(name, "2026-12-20", "2027-01-01"), name);
            assertEquals(1, this.count(name, "2027-01-01", "2028-02-01"), name);
            assertEquals(0, this.count(name, "2025-01-01", "2025-12-01"), name);
            assertEquals(0, this.count(name, "2028-01-10", "2028-02-01"), name);
        }
    }

    // written by an import or another program, a day may come with a time
    @Test
    void aDayKeptWithATimeIsFoundOnTheFirstAndTheLastDay() {
        for (String kept : List.of("2027-03-05 10:00:00", "2027-04-05T10:00:00")) {
            DateModel model = new DateModel();
            model.setDate(kept);
            eruptDao.persist(model);
            String month = kept.substring(0, 8), name = LambdaSee.field(DateModel::getDate);
            assertEquals(1, this.count(name, month + "05", month + "05"), kept);
            assertEquals(1, this.count(name, month + "04", month + "05"), kept);
            assertEquals(1, this.count(name, month + "05", month + "06"), kept);
            assertEquals(0, this.count(name, month + "06", month + "07"), kept);
        }
    }

    // what the page sends for days picked
    private long count(String field, String from, String to) {
        return eruptJpaDao.countErupt(EruptCoreService.getErupt(DateModel.class.getSimpleName()), EruptQuery.builder()
                .conditions(List.of(new Condition(field, List.of(from + "T00:00:00.000", to + "T23:59:59.999"), QueryExpression.RANGE))).build());
    }

}
