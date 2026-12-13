package xyz.erupt.upms.vo;

import com.google.gson.JsonElement;
import lombok.Getter;
import lombok.Setter;

/**
 * A table view as the table page saves it.
 */
@Getter
@Setter
public class TableViewInput {

    private String name;

    private Boolean shared;

    // a JSON object the frontend owns; the server checks its size and shape only
    private JsonElement config;

}
