package xyz.erupt.feedback.pojo;

import lombok.Getter;
import lombok.Setter;
import xyz.erupt.feedback.constant.FeedbackKind;
import xyz.erupt.feedback.constant.FeedbackView;

import java.util.List;

// what the page sends: the words, and the elements they are about
@Getter
@Setter
public class FeedbackInput {

    private FeedbackKind kind;

    private String content;

    private String route;

    private String eruptName;

    private String recordId;

    private String client;

    private List<Target> targets;

    @Getter
    @Setter
    public static class Target {

        private String label;

        private String selector;

        private Context context;

        private At at;

    }

    @Getter
    @Setter
    public static class Context {

        private String erupt;

        private String field;

        private String fieldTitle;

        private FeedbackView view;

        private Integer depth;

        private String trail;

    }

    @Getter
    @Setter
    public static class At {

        private Double x;

        private Double y;

    }

}
