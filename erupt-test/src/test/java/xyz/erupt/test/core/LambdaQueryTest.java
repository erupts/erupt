package xyz.erupt.test.core;

import jakarta.transaction.Transactional;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;
import org.springframework.test.annotation.Rollback;
import xyz.erupt.jpa.dao.EruptLambdaQuery;
import xyz.erupt.jpa.model.BaseModel;
import xyz.erupt.test.EruptApplicationTests;
import xyz.erupt.test.model.query.Grade;
import xyz.erupt.test.model.query.Student;

import java.util.List;

@Rollback
@Transactional
public class LambdaQueryTest extends EruptApplicationTests {

    private Student newStudent(String name, int age) {
        Student s = new Student();
        s.setName(name);
        s.setAge(age);
        eruptDao.persist(s);
        return s;
    }

    @Test
    void orQueryTest() {
        newStudent("Alice", 18);
        newStudent("Bob", 20);
        newStudent("Carol", 22);
        eruptDao.getEntityManager().flush();

        // OR matches two of the three students
        List<Student> result = eruptDao.lambdaQuery(Student.class)
                .or(q -> q.eq(Student::getName, "Alice").eq(Student::getName, "Bob"))
                .orderBy(Student::getName)
                .list();
        Assertions.assertEquals(2, result.size());
        Assertions.assertEquals("Alice", result.get(0).getName());
        Assertions.assertEquals("Bob", result.get(1).getName());

        // AND narrows the OR result
        List<Student> narrowed = eruptDao.lambdaQuery(Student.class)
                .ge(Student::getAge, 20)
                .or(q -> q.eq(Student::getName, "Bob").eq(Student::getName, "Carol"))
                .list();
        Assertions.assertEquals(2, narrowed.size());

        // OR with no match returns empty
        List<Student> empty = eruptDao.lambdaQuery(Student.class)
                .or(q -> q.eq(Student::getName, "Nobody").eq(Student::getName, "Ghost"))
                .list();
        Assertions.assertTrue(empty.isEmpty());

        // Empty consumer is a no-op (no extra AND clause added)
        List<Student> all = eruptDao.lambdaQuery(Student.class)
                .or(q -> {})
                .list();
        Assertions.assertEquals(3, all.size());
    }

    @Test
    void lambdaQueryTest() {
        eruptDao.lambdaQuery(Student.class).eq(Student::getName, "John");
        eruptDao.lambdaQuery(Student.class).with(Student::getGrade)
                .eq(Grade::getName, "A")
                .ne(Grade::getName, "A")
                .le(Grade::getName, "A")
                .lt(Grade::getName, "A")
                .ge(Grade::getName, "A")
                .gt(Grade::getName, "A")
                .in(Grade::getName, "A")
                .notIn(Grade::getName, "A")
                .isNull(Grade::getName)
                .isNotNull(Grade::getName)
                .between(Grade::getName, "A", "B")
                .like(Grade::getName, "B")
                .likeValue(Grade::getName, "B%")
                .orderBy(Grade::getName)
                .with().list();

        eruptDao.lambdaQuery(Student.class)
                .eq(Student::getName, "A")
                .ne(Student::getName, "A")
                .le(Student::getName, "A")
                .lt(Student::getName, "A")
                .ge(Student::getName, "A")
                .gt(Student::getName, "A")
                .in(Student::getName, "A")
                .isNull(Student::getName)
                .isNotNull(Student::getName)
                .between(Student::getName, "A", "B")
                .like(Student::getName, "B")
                .likeValue(Student::getName, "B%")
                .orderBy(Student::getName)
                .with().list();

        eruptDao.lambdaQuery(Student.class)
                .eq(true, Student::getName, "A")
                .ne(true, Student::getName, "A")
                .le(true, Student::getName, "A")
                .lt(true, Student::getName, "A")
                .ge(true, Student::getName, "A")
                .gt(true, Student::getName, "A")
                .in(true, Student::getName, "A")
                .isNull(true, Student::getName)
                .isNotNull(true, Student::getName)
                .between(true, Student::getName, "A", "B")
                .like(true, Student::getName, "B")
                .likeValue(true, Student::getName, "B%")
                .orderBy(true, Student::getName)
                .with().list();
    }

    private void threeStudents() {
        newStudent("Alice", 18);
        newStudent("Alice", 20);
        newStudent("Bob", 22);
        eruptDao.getEntityManager().flush();
    }

    @Test
    void countIgnoresPaging() {
        threeStudents();
        Assertions.assertEquals(3, eruptDao.lambdaQuery(Student.class).limit(1).offset(2).count());
        // the same query can be paged again: the first page() leaves its limit and offset behind
        EruptLambdaQuery<Student> query = eruptDao.lambdaQuery(Student.class).orderBy(Student::getAge);
        Assertions.assertEquals(3, query.page(1, 1).getTotal());
        Assertions.assertEquals(3, query.page(1, 2).getTotal());
        Assertions.assertEquals(22, query.page(1, 2).getList().get(0).getAge());
    }

    @Test
    void distinctCount() {
        threeStudents();
        Assertions.assertEquals(3, eruptDao.lambdaQuery(Student.class).distinct().count());
        Assertions.assertEquals(3, eruptDao.lambdaQuery(Student.class).count(Student::getName));
        Assertions.assertEquals(2, eruptDao.lambdaQuery(Student.class).distinct().count(Student::getName));
        Assertions.assertEquals(2, eruptDao.lambdaQuery(Student.class).distinct().listSelect(Student::getName).size());
    }

    @Test
    void selectLeavesTheQueryReusable() {
        threeStudents();
        EruptLambdaQuery<Student> query = eruptDao.lambdaQuery(Student.class).eq(Student::getName, "Alice");
        Assertions.assertEquals(List.of("Alice", "Alice"), query.listSelect(Student::getName));
        Assertions.assertEquals(2, query.count());
        Assertions.assertEquals("Alice", query.list().get(0).getName());
        Assertions.assertEquals(2, query.listSelect(Student::getName).size());
    }

    @Test
    void selectIntoClass() {
        threeStudents();
        List<Student> names = eruptDao.lambdaQuery(Student.class).orderBy(Student::getAge).listSelect(Student.class, Student::getName);
        Assertions.assertEquals("Bob", names.get(2).getName());
        Assertions.assertNull(names.get(2).getAge());
        Student bob = eruptDao.lambdaQuery(Student.class).eq(Student::getName, "Bob").oneSelect(Student.class, Student::getName, Student::getAge);
        Assertions.assertEquals(22, bob.getAge());
        Assertions.assertEquals("Bob", eruptDao.lambdaQuery(Student.class).eq(Student::getAge, 22).oneSelect(Student.class, Student::getName).getName());
    }

    @Test
    void superclassGetter() {
        Student alice = newStudent("Alice", 18);
        eruptDao.getEntityManager().flush();
        Assertions.assertEquals("Alice", eruptDao.lambdaQuery(Student.class).eq(BaseModel::getId, alice.getId()).one().getName());
        // a getter of an unrelated entity is still refused rather than read off the queried one
        Assertions.assertThrows(RuntimeException.class, () -> eruptDao.lambdaQuery(Student.class).eq(Grade::getName, "Alice").count());
    }

    @Test
    void firstAndExists() {
        threeStudents();
        EruptLambdaQuery<Student> alice = eruptDao.lambdaQuery(Student.class).eq(Student::getName, "Alice").orderByDesc(Student::getAge);
        Assertions.assertEquals(20, alice.first().getAge());
        Assertions.assertEquals(2, alice.list().size());
        Assertions.assertTrue(alice.exists());
        Assertions.assertNull(eruptDao.lambdaQuery(Student.class).eq(Student::getName, "Nobody").first());
        Assertions.assertFalse(eruptDao.lambdaQuery(Student.class).eq(Student::getName, "Nobody").exists());
        // paging belongs to the rows, not to whether there are any
        Assertions.assertTrue(eruptDao.lambdaQuery(Student.class).offset(10).exists());
    }

    @Test
    void typedMinMax() {
        threeStudents();
        Integer max = eruptDao.lambdaQuery(Student.class).max(Student::getAge);
        Integer min = eruptDao.lambdaQuery(Student.class).limit(1).offset(1).min(Student::getAge);
        String last = eruptDao.lambdaQuery(Student.class).max(Student::getName);
        Assertions.assertEquals(22, max);
        Assertions.assertEquals(18, min);
        Assertions.assertEquals("Bob", last);
        Assertions.assertNull(eruptDao.lambdaQuery(Student.class).eq(Student::getName, "Nobody").max(Student::getAge));
    }

}
