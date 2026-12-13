package xyz.erupt.config.handler;

import xyz.erupt.annotation.EruptField;
import xyz.erupt.annotation.sub_field.Edit;
import xyz.erupt.annotation.sub_field.EditType;
import xyz.erupt.annotation.sub_field.sub_edit.*;
import xyz.erupt.config.boot.ConfigValues;
import xyz.erupt.config.model.ConfigItem;
import xyz.erupt.core.i18n.I18nTranslate;
import xyz.erupt.core.util.EditExpr;
import xyz.erupt.linq.lambda.LambdaSee;

import java.util.Map;

/**
 * The control an item's value is typed in follows the item's type: the value stays one column of
 * text, written the way the control of its type writes it.
 *
 * @author YuePeng
 * date 2026-12-12
 */
public class ConfigValueShape implements OnChange<ConfigItem> {

    /** The control of each type, named as the type is ({@link ConfigValues}) */
    public enum Control {
        @EruptField(edit = @Edit(title = "Value", type = EditType.INPUT))
        STRING,
        @EruptField(edit = @Edit(title = "Value", type = EditType.PASSWORD, desc = "Always a secret: masked in the table and the form"))
        PASSWORD,
        @EruptField(edit = @Edit(title = "Value", type = EditType.TEXTAREA, textareaType = @TextareaType(length = 4000, minRows = 3, maxRows = 12)))
        TEXT,
        @EruptField(edit = @Edit(title = "Value", type = EditType.NUMBER))
        NUMBER,
        @EruptField(edit = @Edit(title = "Value", type = EditType.BOOLEAN, boolType = @BoolType(trueText = "true", falseText = "false", type = BoolType.Type.SWITCH)))
        BOOLEAN,
        @EruptField(edit = @Edit(title = "Value", type = EditType.TAGS, tagsType = @TagsType(joinSeparator = ","), desc = "Stored comma-separated; binds to a List or an array"))
        LIST,
        @EruptField(edit = @Edit(title = "Value", type = EditType.KEY_VALUE, desc = "Each entry becomes key.entry, so a Map property binds to it"))
        KEY_VALUE,
        @EruptField(edit = @Edit(title = "Value", type = EditType.CODE_EDITOR, codeEditType = @CodeEditorType(language = "json"), desc = "Flattened into key.path and key[i] properties, the raw text kept under key"))
        JSON,
        @EruptField(edit = @Edit(title = "Value", type = EditType.CODE_EDITOR, codeEditType = @CodeEditorType(language = "yaml"), desc = "A yml fragment; flattened into key.path properties the way Spring reads a file"))
        YAML,
        @EruptField(edit = @Edit(title = "Value", type = EditType.DATE, dateType = @DateType(type = DateType.Type.DATE)))
        DATE,
        @EruptField(edit = @Edit(title = "Value", type = EditType.DATE, dateType = @DateType(type = DateType.Type.DATE_TIME)))
        DATETIME,
        @EruptField(edit = @Edit(title = "Value", type = EditType.DATE, dateType = @DateType(type = DateType.Type.TIME)))
        TIME,
        @EruptField(edit = @Edit(title = "Value", type = EditType.COLOR, colorType = @ColorType))
        COLOR,
        @EruptField(edit = @Edit(title = "Value", type = EditType.ICON, desc = "A Font Awesome class list, read by the application as a string"))
        ICON,
        @EruptField(edit = @Edit(title = "Value", type = EditType.HTML_EDITOR, htmlEditorType = @HtmlEditorType(HtmlEditorType.Type.CKEDITOR)))
        HTML,
        @EruptField(edit = @Edit(title = "Value", type = EditType.ATTACHMENT, attachmentType = @AttachmentType(type = AttachmentType.Type.IMAGE), desc = "The property is the picture's path under erupt.upload-path"))
        IMAGE,
        @EruptField(edit = @Edit(title = "Value", type = EditType.ATTACHMENT, attachmentType = @AttachmentType, desc = "The property is the file's path under erupt.upload-path"))
        ATTACHMENT;

        /** A type nobody declared is text, as the application reads it */
        public static Control of(String type) {
            try {
                return null == type ? STRING : valueOf(type);
            } catch (IllegalArgumentException e) {
                return STRING;
            }
        }

        public Edit edit() {
            try {
                return Control.class.getField(this.name()).getAnnotation(EruptField.class).edit();
            } catch (NoSuchFieldException e) {
                throw new IllegalStateException(e);
            }
        }
    }

    @Override
    public Map<String, String> buildEditExpr(ConfigItem item, String[] params) {
        Edit edit = Control.of(item.getType()).edit();
        return Map.of(LambdaSee.field(ConfigItem::getValue), EditExpr.all(EditExpr.like(edit),
                EditExpr.desc(edit.desc().isEmpty() ? "" : I18nTranslate.$translate(edit.desc()))));
    }

}
