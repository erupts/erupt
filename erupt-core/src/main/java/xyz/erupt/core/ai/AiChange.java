package xyz.erupt.core.ai;

import java.util.List;

/**
 * What an AI tool is about to change, in the words of the page: shown to the user who confirms it and written
 * to the operation log. Secrets are masked by whoever builds it.
 *
 * @param model     title of the model
 * @param operation title of the row operation, null for a plain add, edit or delete
 * @param rows      the rows it acts on or adds
 * @param fields    the fields it writes
 * @param note      what the page would ask before running it, null for nothing
 * @author YuePeng
 */
public record AiChange(String model, String operation, List<Row> rows, List<Field> fields, String note) {

    /**
     * @param id    null for a row yet to be added
     * @param label what the row is called, null when the user may not read it or there are too many
     */
    public record Row(String id, String label) {
    }

    public record Field(String name, String title, String before, String after) {
    }

}
