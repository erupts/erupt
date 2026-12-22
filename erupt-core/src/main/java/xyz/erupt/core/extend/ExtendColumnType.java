package xyz.erupt.core.extend;

import lombok.Getter;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Arrays;

/**
 * The kinds of column a field added at runtime (erupt-designer extend mode) can be stored in:
 * scalars only. The java type is what the field holds; how a kind is declared and read is up to
 * the store, so the same kind works on every database.
 *
 * @author YuePeng
 * date 2026-12-09
 */
@Getter
public enum ExtendColumnType {

    TEXT(String.class),
    // the store's unbounded text: no length to outgrow
    LONG_TEXT(String.class),
    INTEGER(Integer.class),
    LONG(Long.class),
    DECIMAL(BigDecimal.class),
    BOOLEAN(Boolean.class),
    DATE(LocalDate.class),
    DATE_TIME(LocalDateTime.class);

    private final Class<?> javaType;

    ExtendColumnType(Class<?> javaType) {
        this.javaType = javaType;
    }

    // the kind a field of this java type is stored in, the first that holds it
    public static ExtendColumnType of(Class<?> javaType) {
        return Arrays.stream(values()).filter(it -> it.javaType == javaType).findFirst()
                .orElseThrow(() -> new IllegalArgumentException("No extension column holds " + javaType.getName()));
    }

    /**
     * Whether a field of this kind can read a column that already holds values of another kind:
     * text reads text, a date reads a date, a number reads a number no wider than itself.
     */
    public boolean reads(ExtendColumnType column) {
        if (this == column) return true;
        if (javaType == String.class) return column.javaType == String.class;
        if (this == DATE || this == DATE_TIME) return column == DATE || column == DATE_TIME;
        return (this == LONG || this == DECIMAL) && (column == INTEGER || column == LONG);
    }

}
