package xyz.erupt.annotation.sub_field;

import xyz.erupt.annotation.config.Comment;
import xyz.erupt.annotation.config.JavaTypeEnum;
import xyz.erupt.annotation.sub_field.sub_edit.*;

/**
 * @author YuePeng
 * date 2018-09-28.
 */
public enum EditType {
    @EditTypeMapping(desc = "Auto-detected type by framework", allowType = {JavaTypeEnum.any})
    AUTO,
    @EditTypeSearch
    @EditTypeMapping(mapping = InputType.class, desc = "Text input", allowType = {JavaTypeEnum.String, JavaTypeEnum.number})
    INPUT,
    @EditTypeSearch
    @EditTypeMapping(desc = "Password input", allowType = {JavaTypeEnum.String, JavaTypeEnum.number})
    PASSWORD,
    @EditTypeSearch
    @EditTypeMapping(mapping = NumberType.class, desc = "Number input", allowType = {JavaTypeEnum.number})
    NUMBER,
    @EditTypeSearch
    @EditTypeMapping(mapping = SliderType.class, desc = "Number slider", allowType = {JavaTypeEnum.number})
    SLIDER,
    @EditTypeSearch
    @EditTypeMapping(mapping = ColorType.class, desc = "Color picker", allowType = {JavaTypeEnum.String})
    COLOR,
    @EditTypeSearch
    @EditTypeMapping(desc = "Icon picker; stores a Font Awesome class such as \"fa fa-house\", optionally with a color class such as \"icon-red\" or \"icon-primary\" (theme color)", allowType = {JavaTypeEnum.String})
    ICON,
    @EditTypeMapping(mapping = KeyValueType.class, desc = "Key-value pairs: a String holds the JSON object text, a Map<String, String> (e.g. @JdbcTypeCode(SqlTypes.JSON)) holds the object", allowType = {JavaTypeEnum.String, JavaTypeEnum.object}, excelOperator = false)
    KEY_VALUE,
    @EditTypeSearch
    @EditTypeMapping(mapping = RateType.class, desc = "Rating", allowType = {JavaTypeEnum.number})
    RATE,
    @EditTypeSearch
    @EditTypeMapping(mapping = DateType.class, desc = "Date", allowType = {JavaTypeEnum.String, JavaTypeEnum.date})
    DATE,
    @EditTypeSearch
    @EditTypeMapping(mapping = BoolType.class, desc = "Boolean", allowType = {JavaTypeEnum.bool})
    BOOLEAN,
    @EditTypeSearch
    @EditTypeMapping(mapping = ChoiceType.class, desc = "Single select", allowType = {JavaTypeEnum.String, JavaTypeEnum.number})
    CHOICE,
    @EditTypeMapping(mapping = MultiChoiceType.class, desc = "Multi select", allowType = {JavaTypeEnum.object}, excelOperator = false)
    MULTI_CHOICE,
    @EditTypeSearch
    @EditTypeMapping(mapping = TagsType.class, desc = "Tags selector", allowType = {JavaTypeEnum.String, JavaTypeEnum.number})
    TAGS,
    @EditTypeSearch
    @EditTypeMapping(mapping = AutoCompleteType.class, desc = "Auto complete", allowType = {JavaTypeEnum.String})
    AUTO_COMPLETE,
    @EditTypeSearch
    @EditTypeMapping(mapping = TextareaType.class, desc = "Multi-line text area", allowType = {JavaTypeEnum.String}, nameInfer = {"remark"})
    TEXTAREA,
    @EditTypeSearch
    @EditTypeMapping(mapping = HtmlEditorType.class, desc = "Rich text editor", allowType = {JavaTypeEnum.String})
    HTML_EDITOR,
    @EditTypeSearch
    @EditTypeMapping(mapping = CodeEditorType.class, desc = "Code editor", allowType = {JavaTypeEnum.String})
    CODE_EDITOR,
    @EditTypeMapping(desc = "MarkDown editor", allowType = {JavaTypeEnum.String})
    MARKDOWN,
    @EditTypeMapping(mapping = AttachmentType.class, desc = "Attachment upload", allowType = {JavaTypeEnum.String}, excelOperator = false)
    ATTACHMENT,
    @EditTypeMapping(desc = "Map", allowType = {JavaTypeEnum.String}, excelOperator = false)
    MAP,
    @EditTypeMapping(desc = "Custom HTML template", allowType = {JavaTypeEnum.String}, excelOperator = false)
    TPL,
    @EditTypeMapping(desc = "Horizontal divider with description", allowType = {JavaTypeEnum.not_know}, excelOperator = false)
    DIVIDE,
    @EditTypeMapping(mapping = GroupType.class, desc = "Field group", allowType = {JavaTypeEnum.not_know}, excelOperator = false)
    GROUP,
    @EditTypeMapping(mapping = CalloutType.class, desc = "Static callout showing user-defined descriptive content (not persisted)", allowType = {JavaTypeEnum.not_know}, excelOperator = false)
    CALLOUT,
    @EditTypeMapping(mapping = ButtonType.class, desc = "Button that passes all current form values to the backend handler (not persisted)", allowType = {JavaTypeEnum.not_know}, excelOperator = false)
    BUTTON,
    @EditTypeMapping(desc = "Hidden", allowType = {JavaTypeEnum.any}, excelOperator = false)
    HIDDEN,
    @EditTypeMapping(desc = "Empty (still occupies component space)", allowType = {JavaTypeEnum.not_know}, excelOperator = false)
    EMPTY,
    @EditTypeMapping(desc = "Signature pad", allowType = {JavaTypeEnum.String}, excelOperator = false)
    SIGNATURE,

    @Comment("==================================")
    @Comment("The following components are used on complex object fields")
    @Comment("==================================")

    @EditTypeSearch
    @EditTypeMapping(mapping = ReferenceTreeType.class, desc = "Tree reference (many-to-one)", allowType = {JavaTypeEnum.object})
    REFERENCE_TREE,
    @EditTypeSearch
    @EditTypeMapping(mapping = ReferenceTableType.class, desc = "Table reference (many-to-one)", allowType = {JavaTypeEnum.object})
    REFERENCE_TABLE,
    @EditTypeMapping(mapping = CheckboxType.class, desc = "Multi-select (many-to-many)", allowType = {JavaTypeEnum.object}, excelOperator = false)
    CHECKBOX,
    @EditTypeMapping(mapping = TransferType.class, desc = "Transfer list (many-to-many)", allowType = {JavaTypeEnum.object}, excelOperator = false)
    TRANSFER,
    @EditTypeMapping(desc = "Multi-select tree (many-to-many)", allowType = {JavaTypeEnum.object}, excelOperator = false)
    TAB_TREE,
    @EditTypeMapping(desc = "Multi-select table (many-to-many)", allowType = {JavaTypeEnum.object}, excelOperator = false)
    TAB_TABLE_REFER,
    @EditTypeMapping(desc = "Table add (one-to-many)", allowType = {JavaTypeEnum.object}, excelOperator = false)
    TAB_TABLE_ADD,
    @EditTypeMapping(desc = "Multi form blocks (one-to-many)", allowType = {JavaTypeEnum.object}, excelOperator = false)
    MULTI_FORM,
    @EditTypeMapping(desc = "Table merge (one-to-one)", allowType = {JavaTypeEnum.object})
    COMBINE,
}
