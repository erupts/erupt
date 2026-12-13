package xyz.erupt.feedback.constant;

import xyz.erupt.annotation.fun.ChoiceFetchHandler;
import xyz.erupt.annotation.fun.VLModel;
import xyz.erupt.core.i18n.I18nTranslate;

import java.util.Arrays;
import java.util.List;

// what the feedback is about
public enum FeedbackKind {

    BUG,
    SUGGESTION,
    STYLE;

    public static class H implements ChoiceFetchHandler<Void> {

        @Override
        public List<VLModel> fetch(String[] params) {
            return Arrays.stream(FeedbackKind.values()).map(it -> new VLModel(it.name(), I18nTranslate.$translate("feedback." + it.name().toLowerCase()))).toList();
        }

    }

}
