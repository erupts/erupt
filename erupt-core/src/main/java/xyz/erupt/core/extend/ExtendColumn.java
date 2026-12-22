package xyz.erupt.core.extend;

/**
 * A column (or document key) a model's store already holds.
 *
 * @param type   the kind an added field would read it as; null when no added field can hold it
 * @param mapped whether the model's class maps it, so it is not free to bind an added field to
 * @author YuePeng
 * date 2026-12-20
 */
public record ExtendColumn(String name, ExtendColumnType type, boolean mapped) {
}
