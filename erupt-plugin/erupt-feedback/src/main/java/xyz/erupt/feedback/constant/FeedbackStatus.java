package xyz.erupt.feedback.constant;

import xyz.erupt.annotation.fun.ChoiceFetchHandler;
import xyz.erupt.annotation.fun.VLModel;
import xyz.erupt.core.i18n.I18nTranslate;

import java.util.Arrays;
import java.util.List;

// where its handling stands
public enum FeedbackStatus {

    OPEN("#faad14"),
    ACCEPTED("#1677ff"),
    DONE("#52c41a"),
    REJECTED("#8c8c8c");

    // shown as the tag color of the status column
    private final String color;

    FeedbackStatus(String color) {
        this.color = color;
    }

    public static class H implements ChoiceFetchHandler<Void> {

        @Override
        public List<VLModel> fetch(String[] params) {
            return Arrays.stream(FeedbackStatus.values()).map(it -> new VLModel(it.name(), I18nTranslate.$translate("feedback." + it.name().toLowerCase()), null, it.color, false)).toList();
        }

    }

}
