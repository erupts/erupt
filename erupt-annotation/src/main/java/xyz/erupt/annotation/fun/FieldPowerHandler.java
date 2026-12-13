package xyz.erupt.annotation.fun;

import xyz.erupt.annotation.config.Comment;

import java.util.Map;

/**
 * Field-level permissions of the current user: in which scenes a field of a model is hidden from
 * them, masked, or closed to their writes. A field the map leaves out is fully theirs, and so is a
 * scene its entry leaves out, so an empty map changes nothing.
 *
 * @author YuePeng
 * date 2026-12-05
 */
public interface FieldPowerHandler {

    @Comment("Restricted fields of the erupt for the current user, by field name then scene; never null")
    Map<String, Map<Scene, Access>> restrict(String erupt);

    // declared from the strictest to the most lenient
    enum Access {

        @Comment("Gone from the scene, value and all; where it writes, the form leaves the field out and the field is closed")
        HIDDEN,

        @Comment("Shown with its value masked, never searched, sorted or totalled; the field is closed where it writes, and an edit form shows it masked")
        MASKED,

        @Comment("Shown in full; closed where it writes")
        READONLY,

        @Comment("Open, and not to be left empty where it writes")
        REQUIRED;

        @Comment("Whether a rule may name the scene: hidden takes any; masked any that shows a stored value, so not an add; read-only and required the two that write")
        public boolean fits(Scene scene) {
            return switch (this) {
                case HIDDEN -> true;
                case MASKED -> Scene.ADD != scene;
                case READONLY, REQUIRED -> scene.write();
            };
        }

        @Comment("What two grants leave together; null: unrestricted, as either argument may be")
        public static Access lenient(Access a, Access b) {
            if (null == a || null == b) return null;
            return a.ordinal() >= b.ordinal() ? a : b;
        }

        @Comment("What two restrictions leave together; null: unrestricted, when both arguments are")
        public static Access strict(Access a, Access b) {
            if (null == a) return b;
            if (null == b) return a;
            return a.ordinal() <= b.ordinal() ? a : b;
        }

    }

    // where a field meets its user: three scenes read it, two write it
    enum Scene {

        @Comment("The rows of a table and of every view drawn from them, with their search, sort and totals")
        LIST(false),

        @Comment("One record opened, to read or as the values an edit form starts from")
        DETAIL(false),

        @Comment("The rows written to a file")
        EXPORT(false),

        @Comment("A record being added")
        ADD(true),

        @Comment("A stored record being changed")
        EDIT(true);

        private final boolean write;

        Scene(boolean write) {
            this.write = write;
        }

        @Comment("Whether the scene writes the field; any access but required closes it in such a scene")
        public boolean write() {
            return write;
        }

    }

}
