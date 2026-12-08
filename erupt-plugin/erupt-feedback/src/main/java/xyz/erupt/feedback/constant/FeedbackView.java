package xyz.erupt.feedback.constant;

import xyz.erupt.annotation.fun.ChoiceFetchHandler;
import xyz.erupt.annotation.fun.VLModel;
import xyz.erupt.core.i18n.I18nTranslate;

import java.util.Arrays;
import java.util.List;

// where on the page an element sat: list, sheet, edit dialog, anything else
public enum FeedbackView {

    TABLE,
    SHEET,
    FORM,
    PAGE;

    public static class H implements ChoiceFetchHandler<Void> {

        @Override
        public List<VLModel> fetch(String[] params) {
            return Arrays.stream(FeedbackView.values()).map(it -> new VLModel(it.name(), I18nTranslate.$translate("feedback." + it.name().toLowerCase()))).toList();
        }

    }

}
