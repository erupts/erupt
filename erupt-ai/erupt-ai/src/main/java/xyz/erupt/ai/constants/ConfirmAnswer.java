package xyz.erupt.ai.constants;

import lombok.Getter;

/**
 * How a change an AI tool wanted to make was answered.
 *
 * @author YuePeng
 */
@Getter
public enum ConfirmAnswer {

    AGREED(null),
    DECLINED("Declined by the user"),
    EXPIRED("Not confirmed in time"),
    STOPPED("The chat was stopped before it was confirmed");

    // why the tool did not run, which is also the i18n key
    private final String reason;

    ConfirmAnswer(String reason) {
        this.reason = reason;
    }

}
