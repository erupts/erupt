package xyz.erupt.core.util;

import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.reflect.TypeToken;
import lombok.SneakyThrows;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.ClassUtils;
import org.apache.commons.lang3.StringUtils;
import org.apache.commons.lang3.math.NumberUtils;
import xyz.erupt.annotation.EruptField;
import xyz.erupt.annotation.config.QueryExpression;
import xyz.erupt.annotation.constant.AnnotationConst;
import xyz.erupt.annotation.constant.SceneEnum;
import xyz.erupt.annotation.exception.EruptException;
import xyz.erupt.annotation.fun.FieldPowerHandler;
import xyz.erupt.annotation.fun.AttachmentProxy;
import xyz.erupt.annotation.fun.VLModel;
import xyz.erupt.annotation.query.Condition;
import xyz.erupt.annotation.sub_field.Edit;
import xyz.erupt.annotation.sub_field.EditType;
import xyz.erupt.annotation.sub_field.EditTypeSearch;
import xyz.erupt.annotation.sub_field.View;
import xyz.erupt.annotation.sub_field.sub_edit.*;
import xyz.erupt.core.annotation.EruptAttachmentUpload;
import xyz.erupt.core.config.GsonFactory;
import xyz.erupt.core.constant.EruptConst;
import xyz.erupt.core.exception.EruptApiErrorTip;
import xyz.erupt.core.exception.EruptFieldException;
import xyz.erupt.core.exception.EruptWebApiRuntimeException;
import xyz.erupt.core.i18n.I18nTranslate;
import xyz.erupt.core.invoke.FieldPowerInvoke;
import xyz.erupt.core.invoke.DataProxyInvoke;
import xyz.erupt.core.proxy.AnnotationProcess;
import xyz.erupt.core.proxy.ProxyContext;
import xyz.erupt.core.service.EruptApplication;
import xyz.erupt.core.service.EruptCoreService;
import xyz.erupt.core.view.EruptFieldModel;
import xyz.erupt.core.view.EruptModel;
import xyz.erupt.core.view.R;
import xyz.erupt.linq.lambda.LambdaSee;

import java.lang.reflect.Field;
import java.math.BigDecimal;
import java.net.URI;
import java.net.URL;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.time.temporal.IsoFields;
import java.util.*;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * @author YuePeng
 * date 11/1/18.
 */
@Slf4j
public class EruptUtil {

    // Extract the field marked as "erupt" from the "object" and place it into the "map".

    // rows that are not saved yet (no primary key) go last
    @SuppressWarnings({"unchecked", "rawtypes"})
    private static void sortByPrimaryKey(List<Object> rows, String pk) {
        rows.sort(Comparator.comparing(row -> (Comparable) ((Map<String, Object>) row).get(pk),
                Comparator.nullsLast(Comparator.naturalOrder())));
    }

    /**
     * @param valueMapping whether to map to the actual value
     */
    @SneakyThrows
    public static Map<String, Object> generateEruptDataMap(EruptModel eruptModel, Object obj, boolean valueMapping) {
        Map<String, Object> map = new HashMap<>();
        for (EruptFieldModel fieldModel : eruptModel.getEruptFieldModels()) {
            if (AnnotationConst.EMPTY_STR.equals(fieldModel.getEruptField().edit().title()) &&
                    !eruptModel.getErupt().primaryKeyCol().equals(fieldModel.getFieldName())) {
                continue;
            }
            // an added field's value is not in the entity: putExtendValues brings it
            if (fieldModel.isExtend()) continue;
            Field field = fieldModel.getField();
            field.setAccessible(true);
            Object value = field.get(obj);
            // hidden from the user: no value; masked: a text keeps its ends, any other value has no form control that could show a mark, so it stays empty
            FieldPowerHandler.Access access = null == value ? null : FieldPowerInvoke.opened(eruptModel.getEruptName(), fieldModel.getFieldName());
            if (null != access && FieldPowerHandler.Access.READONLY != access) {
                if (FieldPowerHandler.Access.MASKED == access && value instanceof String) map.put(field.getName(), FieldPowerInvoke.mask(value));
                continue;
            }
            if (null != value) {
                EruptField eruptField = fieldModel.getEruptField();
                switch (eruptField.edit().type()) {
                    case NUMBER:
                        Number val = (Number) value;
                        if (val.doubleValue() > GsonFactory.JS_MAX_NUMBER || val.doubleValue() < GsonFactory.JS_MIN_NUMBER) {
                            map.put(field.getName(), val.toString());
                        } else {
                            map.put(field.getName(), value);
                        }
                        break;
                    case REFERENCE_TREE:
                    case REFERENCE_TABLE:
                        String id;
                        String label;
                        if (eruptField.edit().type() == EditType.REFERENCE_TREE) {
                            ReferenceTreeType referenceTreeType = eruptField.edit().referenceTreeType();
                            id = referenceTreeType.id();
                            label = referenceTreeType.label();
                        } else {
                            ReferenceTableType referenceTableType = eruptField.edit().referenceTableType();
                            id = referenceTableType.id();
                            label = referenceTableType.label();
                        }
                        Map<String, Object> referMap = new HashMap<>();
                        Object rid = ReflectUtil.findFieldChain(id, value);
                        if (null == rid) {
                            referMap.put(id, null);
                        } else {
                            referMap.put(id, rid.toString());
                        }
                        referMap.put(label, ReflectUtil.findFieldChain(label, value));
                        for (View view : eruptField.views()) {
                            // Fix the defect where table columns cannot display sub-class properties (e.g. column config like xxx.yyy.zzz), requires a corresponding frontend bug fix.
                            // Fix the issue where sub-class properties cannot be displayed in one-to-many relationships
                            String columnKey = view.column().replace(EruptConst.DOT, "_");
                            Object columnValue = ReflectUtil.findFieldChain(view.column(), value);
                            referMap.put(columnKey, columnValue);
                            map.put(field.getName() + "_" + columnKey, columnValue);
                        }
                        map.put(field.getName(), referMap);
                        break;
                    case COMBINE:
                        map.put(field.getName(), generateEruptDataMap(EruptCoreService.getErupt(fieldModel.getFieldReturnName()), value, valueMapping));
                        break;
                    case CHECKBOX:
                    case TRANSFER:
                    case TAB_TREE:
                        EruptModel tabEruptModel = EruptCoreService.getErupt(fieldModel.getFieldReturnName());
                        Collection<?> collection = (Collection<?>) value;
                        if (!collection.isEmpty()) {
                            Set<Object> idSet = new HashSet<>();
                            Field primaryField = ReflectUtil.findClassField(collection.iterator().next().getClass(),
                                    tabEruptModel.getErupt().primaryKeyCol());
                            for (Object o : collection) {
                                idSet.add(primaryField.get(o));
                            }
                            map.put(field.getName(), idSet);
                        }
                        break;
                    case TAB_TABLE_REFER:
                    case TAB_TABLE_ADD:
                    case MULTI_FORM:
                        EruptModel tabEruptModelRef = EruptCoreService.getErupt(fieldModel.getFieldReturnName());
                        Collection<?> collectionRef = (Collection<?>) value;
                        List<Object> list = new ArrayList<>();
                        for (Object o : collectionRef) {
                            list.add(generateEruptDataMap(tabEruptModelRef, o, valueMapping));
                        }
                        // a Set without @OrderBy reads back in hash order, so the rows would move between opens
                        if (!(collectionRef instanceof List) && !ReflectUtil.hasAnnotationNamed(field, "OrderBy")) {
                            sortByPrimaryKey(list, tabEruptModelRef.getErupt().primaryKeyCol());
                        }
                        map.put(field.getName(), list);
                        break;
                    case PASSWORD:
                        // Never send stored password values to the client; dataTarget restores
                        // the stored value when the placeholder is submitted back unchanged
                        map.put(field.getName(), EruptConst.PASSWORD_PLACEHOLDER);
                        break;
                    case CHOICE:
                        String choiceLabel = valueMapping ? EruptUtil.getChoiceMap(eruptModel, fieldModel).get(value.toString()) : null;
                        map.put(field.getName(), null == choiceLabel ? value : choiceLabel);
                        break;
                    default:
                        if (value instanceof Date d) {
                            map.put(field.getName(), DateUtil.getFormatDate(d, DateUtil.ISO_8601));
                        } else if (value instanceof LocalDate ld) {
                            map.put(field.getName(), ld.format(DateTimeFormatter.ISO_LOCAL_DATE));
                        } else if (value instanceof LocalDateTime ldt) {
                            map.put(field.getName(), ldt.format(DateTimeFormatter.ISO_LOCAL_DATE_TIME));
                        } else {
                            map.put(field.getName(), value);
                        }
                        break;
                }
            }
        }
        return map;
    }

    public static Map<String, String> getChoiceMap(EruptModel eruptModel, Edit edit) {
        Map<String, String> choiceMap = new LinkedHashMap<>();
        getChoiceList(eruptModel, edit).forEach(vl -> choiceMap.put(vl.getValue(), vl.getLabel()));
        return choiceMap;
    }

    public static Map<String, String> getChoiceMap(EruptModel eruptModel, EruptFieldModel fieldModel) {
        Map<String, String> choiceMap = new LinkedHashMap<>();
        getChoiceList(eruptModel, fieldModel).forEach(vl -> choiceMap.put(vl.getValue(), vl.getLabel()));
        return choiceMap;
    }

    public static List<VLModel> getChoiceList(EruptModel eruptModel, EruptFieldModel fieldModel) {
        // a remote erupt's options, fetch handlers included, arrive resolved in its build
        if (eruptModel.isRemote()) {
            return null == fieldModel.getComponentValue() ? new ArrayList<>() : GsonFactory.getGson().fromJson(
                    GsonFactory.getGson().toJsonTree(fieldModel.getComponentValue()), new TypeToken<List<VLModel>>() {
                    }.getType());
        }
        return enumFallback(eruptModel, fieldModel, getChoiceList(eruptModel, fieldModel.getEruptField().edit()));
    }

    public static List<VLModel> getChoiceListFilter(EruptModel eruptModel, EruptFieldModel fieldModel, Object data) {
        return getChoiceListFilter(eruptModel, fieldModel, data, null);
    }

    // parent: the form the row sits in, for a row of a sub-table
    public static List<VLModel> getChoiceListFilter(EruptModel eruptModel, EruptFieldModel fieldModel, Object data, Object parent) {
        return enumFallback(eruptModel, fieldModel, getChoiceListFilter(eruptModel, fieldModel.getEruptField().edit(), data, parent));
    }

    // A CHOICE field typed as a Java enum needs neither vl nor fetchHandler: its constants are the options,
    // stored and submitted by name, labelled by name so a CSV row per constant translates them
    private static List<VLModel> enumFallback(EruptModel eruptModel, EruptFieldModel fieldModel, List<VLModel> vls) {
        Class<?> type = Optional.ofNullable(fieldModel.getField()).map(Field::getType).orElse(null);
        if (null != type && Collection.class.isAssignableFrom(type)) type = ReflectUtil.fieldGenericClass(fieldModel.getField()); // MULTI_CHOICE over Set<Enum>
        if (!vls.isEmpty() || null == type || !type.isEnum()) return vls;
        for (Object constant : type.getEnumConstants()) {
            String name = ((Enum<?>) constant).name();
            vls.add(new VLModel(name, eruptModel.isI18n() ? I18nTranslate.$translate(name) : name));
        }
        return vls;
    }

    @SuppressWarnings("unchecked")
    public static List<VLModel> getChoiceList(EruptModel eruptModel, Edit edit) {
        List<VLModel> vls = new ArrayList<>();
        if (edit.type() == EditType.CHOICE) {
            vls.addAll(Stream.of(edit.choiceType().vl()).map(vl -> new VLModel(vl.value(), vl.label(), vl.desc(), vl.color(), vl.disable())).toList());
            Stream.of(edit.choiceType().fetchHandler()).filter(clazz -> !clazz.isInterface()).forEach(clazz ->
                    Optional.ofNullable(EruptSpringUtil.getBean(clazz).fetch(edit.choiceType().fetchHandlerParams())).ifPresent(vls::addAll));
        } else if (edit.type() == EditType.MULTI_CHOICE) {
            vls.addAll(Stream.of(edit.multiChoiceType().vl()).map(vl -> new VLModel(vl.value(), vl.label(), vl.desc(), vl.color(), vl.disable())).toList());
            Stream.of(edit.multiChoiceType().fetchHandler()).filter(clazz -> !clazz.isInterface()).forEach(clazz ->
                    Optional.ofNullable(EruptSpringUtil.getBean(clazz).fetch(edit.multiChoiceType().fetchHandlerParams())).ifPresent(vls::addAll));
        }
        if (eruptModel.isI18n()) {
            vls.forEach(vl -> vl.setLabel(I18nTranslate.$translate(vl.getLabel())));
        }
        return vls;
    }

    @SuppressWarnings("unchecked")
    public static List<VLModel> getChoiceListFilter(EruptModel eruptModel, Edit edit, Object data) {
        return getChoiceListFilter(eruptModel, edit, data, null);
    }

    @SuppressWarnings("unchecked")
    public static List<VLModel> getChoiceListFilter(EruptModel eruptModel, Edit edit, Object data, Object parent) {
        List<VLModel> vls = new ArrayList<>();
        if (edit.type() == EditType.CHOICE) {
            vls.addAll(Stream.of(edit.choiceType().vl()).map(vl -> new VLModel(vl.value(), vl.label(), vl.desc(), vl.color(), vl.disable())).toList());
            Stream.of(edit.choiceType().fetchHandler()).filter(clazz -> !clazz.isInterface()).forEach(clazz ->
                    Optional.ofNullable(EruptSpringUtil.getBean(clazz).fetchFilter(data, parent, edit.choiceType().fetchHandlerParams())).ifPresent(vls::addAll));
        } else if (edit.type() == EditType.MULTI_CHOICE) {
            vls.addAll(Stream.of(edit.multiChoiceType().vl()).map(vl -> new VLModel(vl.value(), vl.label(), vl.desc(), vl.color(), vl.disable())).toList());
            Stream.of(edit.multiChoiceType().fetchHandler()).filter(clazz -> !clazz.isInterface()).forEach(clazz ->
                    Optional.ofNullable(EruptSpringUtil.getBean(clazz).fetchFilter(data, parent, edit.multiChoiceType().fetchHandlerParams())).ifPresent(vls::addAll));
        }
        if (eruptModel.isI18n()) {
            vls.forEach(vl -> vl.setLabel(I18nTranslate.$translate(vl.getLabel())));
        }
        return vls;
    }

    @SuppressWarnings("unchecked")
    public static List<String> getTagList(TagsType tagsType, Object data) {
        List<String> tags = new ArrayList<>(Arrays.asList(tagsType.tags()));
        Stream.of(tagsType.fetchHandler()).filter(clazz -> !clazz.isInterface())
                .forEach(clazz -> tags.addAll(EruptSpringUtil.getBean(clazz).fetchTags(data, tagsType.fetchHandlerParams())));
        return tags;
    }

    @SuppressWarnings("unchecked")
    public static List<String> getMentionList(TextareaType textareaType, Object data) {
        List<String> mentions = new ArrayList<>(Arrays.asList(textareaType.mentions()));
        Stream.of(textareaType.mentionFetchHandler()).filter(clazz -> !clazz.isInterface())
                .forEach(clazz -> mentions.addAll(EruptSpringUtil.getBean(clazz).fetchTags(data, textareaType.mentionFetchHandlerParams())));
        return mentions;
    }

    @SuppressWarnings("unchecked")
    public static Object convertObjectType(EruptFieldModel eruptFieldModel, Object obj) {
        if (null == obj) return null;
        if (null == eruptFieldModel) {
            if (obj instanceof Number) {
                return obj;
            } else {
                return obj.toString();
            }
        }
        String str = obj.toString();
        Edit edit = eruptFieldModel.getEruptField().edit();
        switch (edit.type()) {
            case DATE:
                if (isDateField(eruptFieldModel.getFieldReturnName())) {
                    return DateUtil.getDate(eruptFieldModel.getField().getType(), str);
                } else {
                    return textDate(edit.dateType().type(), str);
                }
            case REFERENCE_TREE:
            case REFERENCE_TABLE:
                String id = null;
                if (edit.type().equals(EditType.REFERENCE_TREE)) {
                    id = eruptFieldModel.getEruptField().edit().referenceTreeType().id();
                } else if (edit.type().equals(EditType.REFERENCE_TABLE)) {
                    id = edit.referenceTableType().id();
                }
                EruptFieldModel efm = EruptCoreService.getErupt(eruptFieldModel.getFieldReturnName()).getEruptFieldMap().get(id);
                Map<String, Object> map = (Map<String, Object>) obj;
                return TypeUtil.typeStrConvertObject(map.get(id), efm.getField().getType());
            default:
                return TypeUtil.typeStrConvertObject(str, eruptFieldModel.getField().getType());
        }
    }

    // A date kept as text is compared as text, so a bound (a full date and time) takes the form the column holds
    private static String textDate(DateType.Type type, String str) {
        if (str.length() < DateUtil.DATE.length()) return str;
        return switch (type) {
            // the end of a day stays as it is: what was written by others may hold a time as well
            case DATE -> StringUtils.removeEnd(str, "T00:00:00.000");
            case MONTH -> str.substring(0, 7);
            case YEAR -> str.substring(0, 4);
            case WEEK -> {
                LocalDate day = DateUtil.parseLocalDate(str);
                yield String.format("%d-%02d", day.get(IsoFields.WEEK_BASED_YEAR), day.get(IsoFields.WEEK_OF_WEEK_BASED_YEAR));
            }
            default -> str;
        };
    }

    // a field a search condition may name: marked @Search, and of an edit type that can be searched
    public static boolean searchable(EruptFieldModel eruptFieldModel) {
        if (null == eruptFieldModel) return false;
        Edit edit = eruptFieldModel.getEruptField().edit();
        EditTypeSearch editTypeSearch = AnnotationProcess.getEditTypeSearch(edit.type());
        return null != editTypeSearch && editTypeSearch.value() && edit.search().value();
    }

    // what a list request may sort by: the primary key, or a @View marked sortable, named "field", "field.column",
    // or by the key its column has in a row, "field_column"
    public static boolean sortable(EruptModel eruptModel, String sortField) {
        if (null == sortField) return false;
        if (sortField.equals(eruptModel.getErupt().primaryKeyCol())) return true;
        for (EruptFieldModel field : eruptModel.getEruptFieldModels()) {
            String name = field.getFieldName();
            for (View view : field.getEruptField().views()) {
                if (view.sortable() && (sortField.equals(name) || (!view.column().isEmpty() && (sortField.equals(name + EruptConst.DOT + view.column())
                        || sortField.equals(name + "_" + view.column().replace(EruptConst.DOT, "_")))))) return true;
            }
        }
        return false;
    }

    // Generate a valid searchCondition
    public static List<Condition> geneEruptSearchCondition(EruptModel eruptModel, List<Condition> searchCondition) {
        checkEruptSearchNotnull(eruptModel, searchCondition);
        List<Condition> legalConditions = new ArrayList<>();
        if (null != searchCondition) {
            for (Condition condition : searchCondition) {
                EruptFieldModel eruptFieldModel = eruptModel.getEruptFieldMap().get(condition.getKey());
                if (searchable(eruptFieldModel)) {
                    Edit edit = eruptFieldModel.getEruptField().edit();
                    if (condition.getValue() instanceof Collection<?> collection) {
                        if (collection.isEmpty()) {
                            continue;
                        }
                    }
                    // Resolve the effective operator when it is locked by @Search config, or when the request
                    // carries none. lockOperator forces the configured operator and ignores any client-supplied
                    // one, so a crafted request cannot bypass the frontend restriction. SearchProxy resolves AUTO
                    // against ProxyContext (so point it at the owning field first); the AUTO check is a fallback.
                    if (edit.search().lockOperator()
                            || null == condition.getExpression() || QueryExpression.AUTO == condition.getExpression()) {
                        ProxyContext.set(eruptFieldModel.getField(), false);
                        QueryExpression defaultOperator = edit.search().operator();
                        condition.setExpression(QueryExpression.AUTO == defaultOperator ? QueryExpression.EQ : defaultOperator);
                    }
                    legalConditions.add(condition);
                }
            }
        }
        return legalConditions;
    }

    public static void checkEruptSearchNotnull(EruptModel eruptModel, List<Condition> searchCondition) {
        Map<String, Condition> conditionMap = new HashMap<>();
        if (null != searchCondition) {
            searchCondition.forEach(condition -> conditionMap.put(condition.getKey(), condition));
        }
        for (EruptFieldModel fieldModel : eruptModel.getEruptFieldModels()) {
            Edit edit = fieldModel.getEruptField().edit();
            if (edit.search().value() && edit.search().notNull()) {
                Condition condition = conditionMap.get(fieldModel.getFieldName());
                // a null test carries no value and is a condition all the same
                if (null != condition && (QueryExpression.NULL == condition.getExpression() || QueryExpression.NOT_NULL == condition.getExpression())) {
                    continue;
                }
                if (null == condition || null == condition.getValue()
                        || (condition.getValue() instanceof Collection<?> values && values.isEmpty())) {
                    throw new EruptApiErrorTip(R.Status.INFO, edit.title() + " " + I18nTranslate.$translate("erupt.notnull"), R.PromptWay.MESSAGE);
                }
            }
        }
    }

    /**
     * The field rules of a submitted record: not null, format, number, length, XSS, and those of the forms it
     * nests (COMBINE, MULTI_FORM rows). Every refused field is reported at once, one error per field in form
     * order, a COMBINE's inner field by its path and a MULTI_FORM by its first refused row; an XSS hit stops at once. {@code DataProxy#validate} runs only on a record whose fields all
     * passed, as a cross-field rule reads the others, and reports one error.
     */
    public static R<Void> validateEruptValue(EruptModel eruptModel, JsonObject jsonObject) {
        return validateEruptValue(eruptModel, jsonObject, null);
    }

    // scene: the write being validated, whose fields the user's field permissions may require; null: none
    public static R<Void> validateEruptValue(EruptModel eruptModel, JsonObject jsonObject, FieldPowerHandler.Scene scene) {
        List<R.FieldError> errors = new ArrayList<>();
        for (EruptFieldModel field : eruptModel.getEruptFieldModels()) {
            R<Void> result = validateEruptField(eruptModel, field, jsonObject, scene);
            if (result.isSuccess()) continue;
            // a nested form already named its own fields: their paths are prefixed with the one holding that form
            R<Void> under = result.under(field.getFieldName());
            if (result.getPromptWay() == R.PromptWay.DIALOG) return under;
            errors.addAll(under.getErrors());
        }
        if (!errors.isEmpty()) return R.error(errors);
        try {
            DataProxyInvoke.invoke(eruptModel, (dataProxy -> dataProxy.validate(GsonFactory.getGson().fromJson(jsonObject.toString(), eruptModel.getClazz()))));
        } catch (EruptFieldException e) {
            return R.error(List.of(new R.FieldError(e.getField(), e.getMessage())));
        } catch (EruptException e) {
            return R.error(e.getMessage());
        }
        return R.ok();
    }

    /**
     * Validate one field of a submitted payload. Split out of {@link #validateEruptValue} to keep
     * the per-field rules readable; every caller validates a whole row.
     */
    private static R<Void> validateEruptField(EruptModel eruptModel, EruptFieldModel field, JsonObject jsonObject, FieldPowerHandler.Scene scene) {
        {
            Edit edit = field.getEruptField().edit();
            JsonElement value = jsonObject.get(field.getFieldName());
            if (edit.notNull() || (null != scene && FieldPowerInvoke.required(eruptModel.getEruptName(), field.getFieldName(), scene))) {
                if (null == value || value.isJsonNull()) {
                    return R.error(edit.title() + " " + I18nTranslate.$translate("erupt.notnull"));
                } else if (value.isJsonArray() && value.getAsJsonArray().isEmpty()) {
                    // List-valued components (MULTI_FORM, TAB_TABLE_ADD, CHECKBOX, TRANSFER, TAB_TREE, MULTI_CHOICE ...)
                    // submit [] when nothing was chosen, which is as empty as null
                    return R.error(edit.title() + " " + I18nTranslate.$translate("erupt.notnull"));
                } else if (String.class.getSimpleName().equals(field.getFieldReturnName())) {
                    if (StringUtils.isBlank(value.getAsString())) {
                        return R.error(edit.title() + " " + I18nTranslate.$translate("erupt.notnull"));
                    }
                }
            }
            if (edit.type() == EditType.COMBINE) {
                JsonObject combine = jsonObject.getAsJsonObject(field.getFieldName());
                if (null != combine) {
                    R<Void> nested = validateEruptValue(EruptCoreService.getErupt(field.getFieldReturnName()), combine);
                    if (!nested.isSuccess()) {
                        return nested;
                    }
                }
            }
            if (edit.type() == EditType.MULTI_FORM && null != value && value.isJsonArray()) {
                EruptModel subEruptModel = EruptCoreService.getErupt(field.getFieldReturnName());
                if (null != subEruptModel) {
                    JsonArray array = value.getAsJsonArray();
                    for (int i = 0; i < array.size(); i++) {
                        R<Void> nested = validateEruptValue(subEruptModel, array.get(i).getAsJsonObject());
                        if (!nested.isSuccess()) {
                            return R.error(edit.title() + " #" + (i + 1) + ": " + nested.getMessage());
                        }
                    }
                }
            }
            if (!AnnotationConst.EMPTY_STR.equals(edit.dynamic().condition())) {
                if (null == value || value.isJsonNull()) {
                    // an unset field arrives as JSON null, which has no string form
                    JsonElement depend = jsonObject.get(edit.dynamic().dependField());
                    Object dependFieldValue = null == depend || depend.isJsonNull() ? null : depend.getAsString();
                    Map<String, Object> vars = new HashMap<>();
                    vars.put(LambdaSee.field(Dynamic.Var::getValue), dependFieldValue);
                    boolean dynamic = ScriptUtil.eval("!!(" + edit.dynamic().condition() + ")", vars, boolean.class);
                    Dynamic.Ctrl strategy = dynamic ? edit.dynamic().match() : edit.dynamic().noMatch();
                    if (strategy == Dynamic.Ctrl.NOTNULL) {
                        return R.error(edit.title() + " " + I18nTranslate.$translate("erupt.notnull"));
                    }
                }
            }
            if (null != value && !value.isJsonNull() && !AnnotationConst.EMPTY_STR.equals(edit.title())) {
                // XSS Injection Handling
                if (edit.type() == EditType.TEXTAREA || edit.type() == EditType.INPUT) {
                    if (SecurityUtil.xssInspect(value.getAsString())) {
                        return R.errorDialog(edit.title() + " " + I18nTranslate.$translate("erupt.attack.xss"));
                    }
                }
                // Data type validation
                switch (edit.type()) {
                    case NUMBER:
                    case SLIDER:
                        if (!NumberUtils.isCreatable(value.getAsString())) {
                            return R.error(edit.title() + " " + I18nTranslate.$translate("erupt.must.number"));
                        }
                        String refusal = null == field.getField() ? null : refuseInteger(field.getField().getType(), value.getAsString());
                        if (null != refusal) {
                            return R.error(edit.title() + " " + refusal);
                        }
                        break;
                    case INPUT:
                        if (!AnnotationConst.EMPTY_STR.equals(edit.inputType().regex())) {
                            String content = value.getAsString();
                            if (StringUtils.isNotBlank(content)) {
                                if (!Pattern.matches(edit.inputType().regex(), content)) {
                                    return R.error(edit.title() + " " + I18nTranslate.$translate("erupt.incorrect_format"));
                                }
                            }
                        }
                        break;
                    case TEXTAREA:
                        // the frontend maxlength can be bypassed, so enforce it here as well
                        if (value.getAsString().length() > edit.textareaType().length()) {
                            return R.error(edit.title() + " " + I18nTranslate.$translate("erupt.data.limit_length"));
                        }
                        break;
                }
            }
        }
        return R.ok();
    }

    private static final Map<Class<?>, long[]> INTEGER_RANGES = Map.of(
            Byte.class, new long[]{Byte.MIN_VALUE, Byte.MAX_VALUE},
            Short.class, new long[]{Short.MIN_VALUE, Short.MAX_VALUE},
            Integer.class, new long[]{Integer.MIN_VALUE, Integer.MAX_VALUE},
            Long.class, new long[]{Long.MIN_VALUE, Long.MAX_VALUE});

    // Why an integer field cannot hold a number, said before Gson throws on it; null when it can, or is no integer field
    private static String refuseInteger(Class<?> type, String value) {
        long[] range = INTEGER_RANGES.get(ClassUtils.primitiveToWrapper(type));
        if (null == range) return null;
        BigDecimal number;
        try {
            number = new BigDecimal(value);
        } catch (NumberFormatException e) {
            // 0x1F, 1L: a number to isCreatable, not to Gson
            return I18nTranslate.$translate("erupt.must.number");
        }
        // the range first: it is cheap whatever the exponent
        if (number.compareTo(BigDecimal.valueOf(range[0])) < 0) {
            return I18nTranslate.$translate("erupt.value.min").replace("{0}", String.valueOf(range[0]));
        }
        if (number.compareTo(BigDecimal.valueOf(range[1])) > 0) {
            return I18nTranslate.$translate("erupt.value.max").replace("{0}", String.valueOf(range[1]));
        }
        return number.stripTrailingZeros().scale() > 0 ? I18nTranslate.$translate("erupt.value.integer") : null;
    }

    /**
     * Replace PASSWORD field values with the mask placeholder in the given JSON object,
     * recursing into COMBINE sub-objects. Used before writing entity data to logs.
     */
    public static void maskPasswordFields(EruptModel eruptModel, JsonObject jsonObject) {
        for (EruptFieldModel fieldModel : eruptModel.getEruptFieldModels()) {
            String fieldName = fieldModel.getFieldName();
            JsonElement value = jsonObject.get(fieldName);
            if (null == value || value.isJsonNull()) {
                continue;
            }
            EditType editType = fieldModel.getEruptField().edit().type();
            if (editType == EditType.PASSWORD) {
                jsonObject.addProperty(fieldName, EruptConst.PASSWORD_PLACEHOLDER);
            } else if (editType == EditType.COMBINE && value.isJsonObject()) {
                Optional.ofNullable(EruptCoreService.getErupt(fieldModel.getFieldReturnName()))
                        .ifPresent(sub -> maskPasswordFields(sub, value.getAsJsonObject()));
            }
        }
    }

    /**
     * Serialize an erupt entity (or a collection of entities) to JSON with PASSWORD field values masked.
     */
    public static String toMaskedJson(EruptModel eruptModel, Object obj) {
        JsonElement jsonElement = GsonFactory.getGson().toJsonTree(obj);
        if (jsonElement.isJsonObject()) {
            maskPasswordFields(eruptModel, jsonElement.getAsJsonObject());
        } else if (jsonElement.isJsonArray()) {
            jsonElement.getAsJsonArray().forEach(element -> {
                if (element.isJsonObject()) {
                    maskPasswordFields(eruptModel, element.getAsJsonObject());
                }
            });
        }
        return jsonElement.toString();
    }

    public static Object toEruptId(EruptModel eruptModel, String id) {
        Field primaryField = ReflectUtil.findClassField(eruptModel.getClazz(), eruptModel.getErupt().primaryKeyCol());
        return TypeUtil.typeStrConvertObject(id, primaryField.getType());
    }

    /**
     * The rows a sub-table is left with: a submitted row that is already stored (same primary key)
     * is written onto the stored row, which stays in the collection, instead of taking its place.
     * A submitted row is a bare copy; left in the collection of a loaded entity it fails the next
     * flush ("detached entity passed to persist"), which any query a DataProxy runs before the
     * save sets off, and it would drop whatever the row holds beyond its form.
     */
    @SneakyThrows
    private static List<Object> keepStoredRows(EruptFieldModel fieldModel, Collection<Object> stored, Collection<?> submitted) {
        // nothing submitted for the sub-table: its rows stay
        if (null == submitted) return new ArrayList<>(stored);
        List<Object> rows = new ArrayList<>(submitted);
        EruptModel rowModel = EruptCoreService.getErupt(fieldModel.getFieldReturnName());
        if (stored.isEmpty() || null == rowModel) return rows;
        Field pk = ReflectUtil.findClassField(rowModel.getClazz(), rowModel.getErupt().primaryKeyCol());
        if (null == pk) return rows;
        pk.setAccessible(true);
        Map<Object, Object> storedByPk = new HashMap<>();
        for (Object row : stored) Optional.ofNullable(pk.get(row)).ifPresent(id -> storedByPk.put(id, row));
        rows.replaceAll(row -> {
            try {
                Object kept = null == pk.get(row) ? null : storedByPk.get(pk.get(row));
                return null == kept ? row : dataTarget(rowModel, row, kept, SceneEnum.EDIT);
            } catch (IllegalAccessException e) {
                throw new IllegalStateException(e);
            }
        });
        return rows;
    }

    // Copy the non-empty data source of object A to object B
    public static Object dataTarget(EruptModel eruptModel, Object data, Object target, SceneEnum sceneEnum) {
        for (EruptFieldModel fieldModel : eruptModel.getEruptFieldModels()) {
            dataTargetField(fieldModel, data, target, sceneEnum);
        }
        return target;
    }

    /**
     * Copy one field from the submitted carrier onto the stored entity. Split out of
     * {@link #dataTarget} so a partial update (single cell) applies exactly the same readonly,
     * PASSWORD placeholder, auto-trim and collection semantics to the field it changes.
     */
    public static void dataTargetField(EruptFieldModel fieldModel, Object data, Object target, SceneEnum sceneEnum) {
        // an added field is written to its column by extendValues, not onto the entity
        if (fieldModel.isExtend()) return;
        {
            EruptField eruptField = fieldModel.getEruptField();
            boolean readonly = sceneEnum == SceneEnum.EDIT ? eruptField.edit().readonly().edit() : eruptField.edit().readonly().add();
            if (eruptField.edit().readonly().allowChange()) {
                readonly = false;
            }
            if (StringUtils.isNotBlank(eruptField.edit().title()) && !readonly) {
                Field f = fieldModel.getField();
                try {
                    f.setAccessible(true);
                    if (eruptField.edit().type() == EditType.PASSWORD && sceneEnum == SceneEnum.EDIT
                            && EruptConst.PASSWORD_PLACEHOLDER.equals(f.get(data))) {
                        // The client echoed the mask placeholder back unchanged -> keep the stored value.
                        // An explicitly cleared or newly typed value still overwrites below.
                    } else if (eruptField.edit().type() == EditType.TAB_TABLE_ADD
                            || eruptField.edit().type() == EditType.MULTI_FORM) {
                        @SuppressWarnings("unchecked")
                        Collection<Object> s = (Collection<Object>) f.get(target);
                        if (null == s) {
                            f.set(target, f.get(data));
                        } else {
                            List<Object> rows = keepStoredRows(fieldModel, s, (Collection<?>) f.get(data));
                            s.clear();
                            s.addAll(rows);
                            f.set(target, s);
                        }
                    } else {
                        if (eruptField.edit().type() == EditType.INPUT && eruptField.edit().inputType().autoTrim() && null != f.get(data)) {
                            f.set(target, f.get(data).toString().trim());
                        } else {
                            f.set(target, f.get(data));
                        }
                    }
                } catch (IllegalAccessException e) {
                    log.error("erupt data copy error", e);
                }
            }
        }
    }

    /**
     * Reflective field-by-field copy driven by the erupt model. Unlike bean-property copying this
     * also works for runtime-generated carrier classes (erupt-designer), which declare plain
     * fields and no accessors.
     */
    public static void copyEruptFields(EruptModel eruptModel, Object source, Object target) {
        for (EruptFieldModel fieldModel : eruptModel.getEruptFieldModels()) {
            if (fieldModel.isExtend()) continue;
            Field field = fieldModel.getField();
            try {
                field.setAccessible(true);
                field.set(target, field.get(source));
            } catch (IllegalAccessException e) {
                log.error("erupt data copy error", e);
            }
        }
    }

    /**
     * The submitted values of the fields added to the model at runtime (erupt-designer extend mode),
     * typed for their columns. Only the fields the payload names are returned, so an absent one keeps
     * its stored value; so does one the form shows read-only or the user's field permissions close.
     */
    public static Map<String, Object> extendValues(EruptModel eruptModel, JsonObject data, SceneEnum sceneEnum) {
        Map<String, Object> values = new LinkedHashMap<>();
        FieldPowerHandler.Scene scene = sceneEnum == SceneEnum.ADD ? FieldPowerHandler.Scene.ADD : FieldPowerHandler.Scene.EDIT;
        for (EruptFieldModel fieldModel : eruptModel.getEruptFieldModels()) {
            if (!fieldModel.isExtend() || !data.has(fieldModel.getFieldName())) continue;
            Edit edit = fieldModel.getEruptField().edit();
            boolean readonly = sceneEnum == SceneEnum.EDIT ? edit.readonly().edit() : edit.readonly().add();
            if (readonly && !edit.readonly().allowChange()) continue;
            FieldPowerHandler.Access access = FieldPowerInvoke.access(eruptModel.getEruptName(), fieldModel.getFieldName(), scene);
            if (FieldPowerHandler.Access.HIDDEN == access || FieldPowerHandler.Access.READONLY == access
                    || FieldPowerHandler.Access.MASKED == access) continue;
            JsonElement value = data.get(fieldModel.getFieldName());
            Object typed = null == value || value.isJsonNull() ? null
                    : GsonFactory.getGson().fromJson(value, fieldModel.getField().getGenericType());
            if (typed instanceof String text && edit.type() == EditType.INPUT && edit.inputType().autoTrim()) typed = text.trim();
            values.put(fieldModel.getFieldName(), typed);
        }
        return values;
    }

    // The stored values of the model's added fields put into a record's map, shown as generateEruptDataMap shows the others
    public static void putExtendValues(EruptModel eruptModel, Map<String, Object> values, Map<String, Object> map) {
        values.forEach((name, value) -> {
            if (null == value) return;
            FieldPowerHandler.Access access = FieldPowerInvoke.opened(eruptModel.getEruptName(), name);
            if (null != access && FieldPowerHandler.Access.READONLY != access) {
                if (FieldPowerHandler.Access.MASKED == access && value instanceof String) map.put(name, FieldPowerInvoke.mask(value));
                return;
            }
            map.put(name, value);
        });
    }

    // Clear the default values generated by serialized objects (verified through JSON strings)
    public static void clearObjectDefaultValueByJson(Object obj, JsonObject data) {
        ReflectUtil.findClassAllFields(obj.getClass(), field -> {
            try {
                field.setAccessible(true);
                if (null != field.get(obj)) {
                    if (!data.has(field.getName())) {
                        field.set(obj, null);
                    }
                }
            } catch (IllegalAccessException e) {
                log.error("erupt clear error", e);
            }
        });
    }

    /**
     * Convert the JSON string to an erupt entity object
     *
     * @param json      JSON object
     * @param extraData Additional supplementary reflection data
     */
    @SneakyThrows
    public static Object jsonToEruptEntity(EruptModel eruptModel, JsonObject json, Map<String, Object> extraData) throws InstantiationException, IllegalAccessException {
        Gson gson = GsonFactory.getGson();
        Object o = gson.fromJson(json.toString(), eruptModel.getClazz());
        EruptUtil.clearObjectDefaultValueByJson(o, json);
        Object obj = EruptUtil.dataTarget(eruptModel, o, eruptModel.getClazz().getDeclaredConstructor().newInstance(), SceneEnum.ADD);
        if (null != extraData) {
            for (String key : extraData.keySet()) {
                Field field = ReflectUtil.findClassField(eruptModel.getClazz(), key);
                field.setAccessible(true);
                field.set(obj, gson.fromJson(extraData.get(key).toString(), field.getType()));
            }
        }
        return obj;
    }

    /**
     * Obtain the attachment upload proxy.
     *
     * @return AttachmentProxy
     */
    public static AttachmentProxy findAttachmentProxy() {
        EruptAttachmentUpload eruptAttachmentUpload = EruptApplication.getPrimarySource().getAnnotation(EruptAttachmentUpload.class);
        return null == eruptAttachmentUpload ? null : EruptSpringUtil.getBean(eruptAttachmentUpload.value());
    }

    /**
     * Remote attachment url for a stored path. The path is data that reached the database
     * through an upload, so appending it to the configured domain is not enough on its own:
     * a path opening with {@code @} or {@code .} reads as userinfo or as more of the host name
     * and sends the request elsewhere. The assembled url keeps the domain's scheme, host and
     * port or it is refused.
     */
    @SneakyThrows
    public static URL attachmentUrl(AttachmentProxy attachmentProxy, String path) {
        URI domain = URI.create(attachmentProxy.fileDomain());
        URI target = URI.create(attachmentProxy.fileDomain() + path).normalize();
        if (!Objects.equals(domain.getScheme(), target.getScheme())
                || !Objects.equals(domain.getHost(), target.getHost())
                || domain.getPort() != target.getPort()) {
            throw new EruptWebApiRuntimeException("Illegal attachment path → " + path);
        }
        return target.toURL();
    }

    // Is it a time field?
    public static boolean isDateField(String fieldType) {
        if (Date.class.getSimpleName().equals(fieldType)) {
            return true;
        } else if (LocalDate.class.getSimpleName().equals(fieldType)) {
            return true;
        } else if (LocalTime.class.getSimpleName().equals(fieldType)) {
            return true;
        } else {
            return LocalDateTime.class.getSimpleName().equals(fieldType);
        }
    }

    // What a date field holds, read from its Java type; a java.util.Date is a timestamp unless JPA's
    // @Temporal (matched by name: core has no JPA dependency) narrows it. A String keeps the old DATE default
    @SneakyThrows
    public static DateType.Type inferDateType(Field field) {
        Class<?> type = field.getType();
        if (LocalDateTime.class == type) return DateType.Type.DATE_TIME;
        if (LocalTime.class == type) return DateType.Type.TIME;
        if (Date.class == type) {
            return switch (ReflectUtil.annotationNamed(field, "Temporal").map(it -> ReflectUtil.annotationValue(it, "value")).orElse("")) {
                case "DATE" -> DateType.Type.DATE;
                case "TIME" -> DateType.Type.TIME;
                default -> DateType.Type.DATE_TIME;
            };
        }
        return DateType.Type.DATE;
    }

}
