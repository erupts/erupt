package xyz.erupt.report.service;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.util.StreamUtils;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.spy;

/**
 * What the default functions write into the SQL of a report: a filter value stays inside its literal.
 */
class ReportLiteralTest {

    private final ReportService reportService = new ReportService();

    @BeforeEach
    void setUp() throws Exception {
        ScriptService scripts = spy(new ScriptService());
        doReturn(StreamUtils.copyToString(ReportLiteralTest.class.getResourceAsStream("/BiDefaultFunction.js"), StandardCharsets.UTF_8))
                .when(scripts).findFunction();
        ReflectionTestUtils.setField(reportService, "scriptService", scripts);
    }

    @Test
    void ordinaryValuesAreWrittenAsBefore() {
        assertEquals("where 1=1  and name like '%ann%'", this.sql("where 1=1 ${like('name','q')}", "ann"));
        assertEquals(" and day between '2027-01-01' and '2027-01-31'", this.sql("${range('day','q')}", List.of("2027-01-01", "2027-01-31")));
        assertEquals(" and age >= '18'", this.sql("${range('age','q')}", Arrays.asList("18", null)));
        assertEquals(" and name=:q", this.sql("${and('name','q')}", "O'Brien"));
        assertEquals("", this.sql("${like('name','q')}", null));
    }

    @Test
    void aQuoteDoesNotEndTheLiteral() {
        assertEquals(" and name like '%O''Brien%'", this.sql("${like('name','q')}", "O'Brien"));
        assertEquals(" and day between 'a''b' and 'c''d'", this.sql("${range('day','q')}", List.of("a'b", "c'd")));
        assertEquals(" and name like '%a\\\\''b%'", this.sql("${like('name','q')}", "a\\'b"));
        assertEquals(" and name like '%{k''=v''}%'", this.sql("${like('name','q')}", Map.of("k'", "v'")));
    }

    @Test
    void aValueIsNotReadAsAPlaceholder() {
        assertEquals(" and name like '%${1+1}%' 2", this.sql("${like('name','q')} ${1+1}", "${1+1}"));
    }

    private String sql(String express, Object value) {
        Map<String, Object> query = new HashMap<>();
        query.put("q", value);
        return ReflectionTestUtils.invokeMethod(reportService, "processPlaceHolder", express, query);
    }

}
