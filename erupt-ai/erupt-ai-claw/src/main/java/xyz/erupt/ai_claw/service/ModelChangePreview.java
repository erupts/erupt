package xyz.erupt.ai_claw.service;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import jakarta.annotation.Resource;
import org.apache.commons.lang3.StringUtils;
import org.springframework.stereotype.Service;
import xyz.erupt.annotation.sub_erupt.RowOperation;
import xyz.erupt.annotation.sub_field.Edit;
import xyz.erupt.annotation.sub_field.View;
import xyz.erupt.core.ai.AiChange;
import xyz.erupt.core.config.GsonFactory;
import xyz.erupt.core.constant.EruptConst;
import xyz.erupt.core.controller.EruptDataController;
import xyz.erupt.core.exception.EruptWebApiRuntimeException;
import xyz.erupt.core.i18n.I18nTranslate;
import xyz.erupt.core.invoke.DataProcessorManager;
import xyz.erupt.core.service.EruptCoreService;
import xyz.erupt.core.service.EruptService;
import xyz.erupt.core.util.EruptUtil;
import xyz.erupt.core.util.ReflectUtil;
import xyz.erupt.core.view.EruptFieldModel;
import xyz.erupt.core.view.EruptModel;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import java.util.stream.StreamSupport;

/**
 * Says what a write to a model would change, field by field as its form names and shows them. What the user may
 * not read stays unread: a row is opened the way its detail page opens it.
 *
 * @author YuePeng
 */
@Service
public class ModelChangePreview {

    // rows told by name, and the length of one
    private static final int MAX_LABELS = 20, MAX_TEXT = 60;

    @Resource
    private EruptDataController eruptDataController;

    @Resource
    private EruptService eruptService;

    public AiChange add(EruptModel model, JsonObject data) {
        return new AiChange(title(model), null, List.of(new AiChange.Row(null, model.isRemote() ? null : this.label(model, data))), this.given(model, data), null);
    }

    /**
     * Several changes of a kind as one: a field is then named after its row, or after its number where the row is yet to come.
     */
    public static AiChange all(List<AiChange> changes) {
        AiChange first = changes.get(0);
        if (changes.size() == 1) return first;
        return new AiChange(first.model(), null, changes.stream().flatMap(it -> it.rows().stream()).toList(), IntStream.range(0, changes.size()).boxed()
                .flatMap(i -> changes.get(i).fields().stream().map(it -> new AiChange.Field(StringUtils.defaultString(rowId(changes.get(i)), String.valueOf(i + 1)) + EruptConst.DOT + it.name(), it.title(), it.before(), it.after()))).toList(), null);
    }

    private static String rowId(AiChange change) {
        return change.rows().isEmpty() ? null : change.rows().get(0).id();
    }

    public AiChange edit(EruptModel model, JsonObject data) {
        if (model.isRemote()) return new AiChange(title(model), null, List.of(new AiChange.Row(null, null)), this.given(model, data), null);
        String id = data.get(model.getErupt().primaryKeyCol()).getAsString();
        JsonObject stored = this.stored(model, id);
        List<AiChange.Field> fields = new ArrayList<>();
        for (EruptFieldModel field : model.getEruptFieldModels()) {
            Edit edit = field.getEruptField().edit();
            if (StringUtils.isBlank(edit.title()) || edit.readonly().edit() && !edit.readonly().allowChange()) continue;
            JsonElement before = stored.get(field.getFieldName()), after = data.get(field.getFieldName());
            // a field left out is emptied by the save, and has to be seen here; an added one is left as it is
            if (null == after && field.isExtend()) continue;
            if (Objects.equals(key(field, before), key(field, after))) continue;
            fields.add(new AiChange.Field(field.getFieldName(), I18nTranslate.$translate(edit.title()), this.text(model, field, before), this.text(model, field, after)));
        }
        return new AiChange(title(model), null, List.of(new AiChange.Row(id, label(model, stored))), fields, null);
    }

    public AiChange delete(EruptModel model, List<String> ids) {
        // a row out of reach refuses the batch: nobody is asked about it
        if (!model.isRemote()) eruptService.verifyIdPermissions(model, ids);
        return new AiChange(title(model), null, this.rows(model, ids), List.of(), null);
    }

    public AiChange operate(EruptModel model, RowOperation operation, List<String> ids, String form) {
        return new AiChange(title(model), I18nTranslate.$translate(operation.title()), this.rows(model, null == ids ? List.of() : ids),
                StringUtils.isBlank(form) || void.class == operation.eruptClass() ? List.of()
                        : this.given(EruptCoreService.getErupt(operation.eruptClass().getSimpleName()), JsonParser.parseString(form).getAsJsonObject()),
                StringUtils.isBlank(operation.callHint()) ? null : I18nTranslate.$translate(operation.callHint()));
    }

    // all the data says: a field the form does not show reaches the operation as well, and goes by its own name here.
    // The fields of a cloud node model are not known
    private List<AiChange.Field> given(EruptModel model, JsonObject data) {
        if (model.isRemote()) return data.entrySet().stream().map(it -> new AiChange.Field(it.getKey(), it.getKey(), null, plain(it.getValue()))).toList();
        Stream<AiChange.Field> known = model.getEruptFieldModels().stream().filter(it -> data.has(it.getFieldName())).map(it -> new AiChange.Field(it.getFieldName(),
                StringUtils.defaultIfBlank(I18nTranslate.$translate(it.getEruptField().edit().title()), it.getFieldName()), null, this.text(model, it, data.get(it.getFieldName()))));
        return Stream.concat(known, data.entrySet().stream().filter(it -> !model.getEruptFieldMap().containsKey(it.getKey()))
                .map(it -> new AiChange.Field(it.getKey(), it.getKey(), null, plain(it.getValue())))).toList();
    }

    private List<AiChange.Row> rows(EruptModel model, List<String> ids) {
        return IntStream.range(0, ids.size()).mapToObj(i -> new AiChange.Row(ids.get(i), i < MAX_LABELS && !model.isRemote() ? this.label(model, ids.get(i)) : null)).toList();
    }

    private String label(EruptModel model, String id) {
        try {
            return label(model, this.stored(model, id));
        } catch (EruptWebApiRuntimeException e) {
            // may delete it, may not open it
            return null;
        }
    }

    // the first column with a value: what its table leads with is what a row goes by
    private String label(EruptModel model, JsonObject stored) {
        return model.getEruptFieldModels().stream()
                .filter(it -> !it.getFieldName().equals(model.getErupt().primaryKeyCol()) && Arrays.stream(it.getEruptField().views()).anyMatch(View::show))
                .map(it -> this.text(model, it, stored.get(it.getFieldName()))).filter(StringUtils::isNotBlank).findFirst().map(it -> StringUtils.abbreviate(it, MAX_TEXT)).orElse(null);
    }

    private JsonObject stored(EruptModel model, String id) {
        return GsonFactory.getGson().toJsonTree(eruptDataController.getEruptDataById(model.getEruptName(), id)).getAsJsonObject();
    }

    private static String title(EruptModel model) {
        return model.isRemote() ? model.getEruptName() : I18nTranslate.$translate(model.getErupt().name());
    }

    // ---------- a value, to compare and to show ----------

    private static boolean empty(JsonElement value) {
        return null == value || value.isJsonNull() || value.isJsonArray() && value.getAsJsonArray().isEmpty()
                || value.isJsonPrimitive() && value.getAsString().isBlank();
    }

    private static Object key(EruptFieldModel field, JsonElement value) {
        if (empty(value)) return null;
        return switch (field.getEruptField().edit().type()) {
            case REFERENCE_TABLE, REFERENCE_TREE -> id(value, idColumn(field));
            case CHECKBOX, TRANSFER, TAB_TREE -> value.isJsonArray() ? stream(value.getAsJsonArray())
                    .map(it -> id(it, idColumn(field))).collect(Collectors.toSet()) : value;
            case DATE -> date(value);
            default -> value.isJsonPrimitive() && EruptFieldModel.NUMBER.equals(field.getFieldReturnName())
                    ? value.getAsBigDecimal().stripTrailingZeros() : value.isJsonPrimitive() ? value.getAsString() : value;
        };
    }

    private String text(EruptModel model, EruptFieldModel field, JsonElement value) {
        if (empty(value)) return null;
        Edit edit = field.getEruptField().edit();
        return switch (edit.type()) {
            case PASSWORD -> EruptConst.PASSWORD_PLACEHOLDER;
            case CHOICE -> StringUtils.defaultIfBlank(EruptUtil.getChoiceMap(model, field).get(plain(value)), plain(value));
            case BOOLEAN -> I18nTranslate.$translate(Boolean.parseBoolean(plain(value)) ? edit.boolType().trueText() : edit.boolType().falseText());
            case REFERENCE_TABLE, REFERENCE_TREE -> this.referred(field, value);
            case CHECKBOX, TRANSFER, TAB_TREE -> value.isJsonArray() ? stream(value.getAsJsonArray()).map(it -> this.referred(field, it)).filter(Objects::nonNull).collect(Collectors.joining("; ")) : plain(value);
            case DATE -> date(value);
            default -> plain(masked(field, value));
        };
    }

    // one way to write a moment: the stored row says 2026-12-31T00:00:00.000 where a model says 2026-12-31
    private static String date(JsonElement value) {
        return value.getAsString().replace('T', ' ').replaceFirst("\\.0+$", "").replaceFirst(" 00:00(:00)?$", "");
    }

    // the label the picker would show. Only the id of one the user may not pick, or that is not there
    private String referred(EruptFieldModel field, JsonElement value) {
        // read from the stored row; what the model itself wrote as a label is not to be trusted
        String id = id(value, idColumn(field));
        EruptModel referred = EruptCoreService.getErupt(field.getFieldReturnName());
        if (null == id || null == referred) return id;
        Edit edit = field.getEruptField().edit();
        String label = switch (edit.type()) {
            case REFERENCE_TREE -> edit.referenceTreeType().label();
            case CHECKBOX -> edit.checkboxType().label();
            case TRANSFER -> edit.transferType().label();
            case TAB_TREE -> referred.getErupt().tree().label();
            default -> edit.referenceTableType().label();
        };
        try {
            eruptService.verifyIdPermissions(referred, id);
            Object row = DataProcessorManager.getEruptDataProcessor(referred.getClazz()).findDataById(referred, EruptUtil.toEruptId(referred, id));
            return Objects.toString(ReflectUtil.findFieldChain(label, row), id);
        } catch (RuntimeException | IllegalAccessException e) {
            return "#" + id;
        }
    }

    private static String idColumn(EruptFieldModel field) {
        Edit edit = field.getEruptField().edit();
        return switch (edit.type()) {
            case REFERENCE_TREE -> edit.referenceTreeType().id();
            case CHECKBOX, TRANSFER, TAB_TREE -> EruptCoreService.getErupt(field.getFieldReturnName()).getErupt().primaryKeyCol();
            default -> edit.referenceTableType().id();
        };
    }

    private static String id(JsonElement value, String column) {
        JsonElement id = value.isJsonObject() ? value.getAsJsonObject().get(column) : value;
        return empty(id) ? null : id.getAsString();
    }

    // the passwords of a sub form, or of the rows of one
    private static JsonElement masked(EruptFieldModel field, JsonElement value) {
        EruptModel sub = value.isJsonPrimitive() ? null : EruptCoreService.getErupt(field.getFieldReturnName());
        if (null == sub) return value;
        JsonElement copy = value.deepCopy();
        (copy.isJsonArray() ? stream(copy.getAsJsonArray()) : Stream.of(copy)).filter(JsonElement::isJsonObject)
                .forEach(it -> EruptUtil.maskPasswordFields(sub, it.getAsJsonObject()));
        return copy;
    }

    private static String plain(JsonElement value) {
        if (empty(value)) return null;
        String text = value.isJsonPrimitive() ? value.getAsString()
                : value.isJsonArray() ? stream(value.getAsJsonArray()).map(ModelChangePreview::plain).filter(Objects::nonNull).collect(Collectors.joining("; "))
                : value.getAsJsonObject().entrySet().stream().map(it -> plain(it.getValue())).filter(Objects::nonNull).collect(Collectors.joining(" / "));
        return text;
    }

    private static Stream<JsonElement> stream(JsonArray array) {
        return StreamSupport.stream(array.spliterator(), false);
    }

}
