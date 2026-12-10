package xyz.erupt.jpa.extend;

import lombok.Getter;
import org.hibernate.type.SqlTypes;

import java.math.BigDecimal;
import java.sql.Types;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Arrays;

/**
 * The kinds of column a field added at runtime (erupt-designer extend mode) can be stored in:
 * scalars only. The java type is what the field holds and what Hibernate's {@code column()} reads
 * the column as; the DDL type comes from the dialect, so the same kind works on every database.
 *
 * @author YuePeng
 * date 2026-12-09
 */
@Getter
public enum ExtendColumnType {

    TEXT(String.class, Types.VARCHAR, 255L, null, null),
    // the dialect's unbounded text (text, longtext, clob, varchar(max)): no length to outgrow, nothing counted into the row size
    LONG_TEXT(String.class, SqlTypes.LONG32VARCHAR, null, null, null),
    INTEGER(Integer.class, Types.INTEGER, null, null, null),
    LONG(Long.class, Types.BIGINT, null, null, null),
    DECIMAL(BigDecimal.class, Types.DECIMAL, null, 18, 4),
    BOOLEAN(Boolean.class, Types.BOOLEAN, null, null, null),
    DATE(LocalDate.class, Types.DATE, null, null, null),
    DATE_TIME(LocalDateTime.class, Types.TIMESTAMP, null, null, null);

    private final Class<?> javaType;

    private final int sqlType;

    private final Long length;

    private final Integer precision;

    private final Integer scale;

    ExtendColumnType(Class<?> javaType, int sqlType, Long length, Integer precision, Integer scale) {
        this.javaType = javaType;
        this.sqlType = sqlType;
        this.length = length;
        this.precision = precision;
        this.scale = scale;
    }

    // the kind a field of this java type is stored in, the first that holds it
    public static ExtendColumnType of(Class<?> javaType) {
        return Arrays.stream(values()).filter(it -> it.javaType == javaType).findFirst()
                .orElseThrow(() -> new IllegalArgumentException("No extension column holds " + javaType.getName()));
    }

}
