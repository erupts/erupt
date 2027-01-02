package xyz.erupt.upms.widget;

import jakarta.annotation.Resource;
import org.apache.commons.lang3.StringUtils;
import org.springframework.stereotype.Component;
import xyz.erupt.annotation.config.QueryExpression;
import xyz.erupt.annotation.fun.VLModel;
import xyz.erupt.annotation.query.Condition;
import xyz.erupt.annotation.sub_field.Edit;
import xyz.erupt.annotation.sub_field.EditType;
import xyz.erupt.annotation.sub_field.View;
import xyz.erupt.annotation.sub_field.ViewType;
import xyz.erupt.core.constant.EruptConst;
import xyz.erupt.core.context.MetaContext;
import xyz.erupt.core.context.MetaErupt;
import xyz.erupt.core.i18n.I18nTranslate;
import xyz.erupt.core.service.EruptCoreService;
import xyz.erupt.core.service.EruptService;
import xyz.erupt.core.util.DateUtil;
import xyz.erupt.core.util.EruptUtil;
import xyz.erupt.core.view.EruptFieldModel;
import xyz.erupt.core.view.EruptModel;
import xyz.erupt.core.view.Page;
import xyz.erupt.core.view.TableQuery;
import xyz.erupt.core.widget.EruptWidget;
import xyz.erupt.upms.service.EruptUserService;
import xyz.erupt.upms.service.EruptWidgetService;
import xyz.erupt.upms.widget.DataConfig.Filter;
import xyz.erupt.upms.widget.DataConfig.Show;

import java.time.LocalDate;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * Business records as a tile, no class to write for them: a table the user may open, narrowed by the table's own
 * search conditions, as a number or as its first few records.
 * <p>
 * It is asked the way the table's page asks, so everyone sees the records their roles leave them. That road drops a
 * condition the user may not search by without a word, which here would show the number of everything under the name
 * of a few: a tile answers all of its conditions or none.
 *
 * @author YuePeng
 * date 2026/12/31
 */
@Component
public class DataWidget implements EruptWidget<DataConfig> {

    // what a cell of a tile has room for
    private static final Set<ViewType> DRAWN = EnumSet.of(ViewType.TEXT, ViewType.SAFE_TEXT, ViewType.NUMBER, ViewType.PROGRESS,
            ViewType.DATE, ViewType.DATE_TIME, ViewType.BOOLEAN);

    // written for a program to read: only shown when asked for
    private static final Set<EditType> CODED = EnumSet.of(EditType.CODE_EDITOR, EditType.KEY_VALUE);

    private static final int COLUMNS = 4, MAX_ROWS = 20, MAX_DAYS = 366;

    private static final DateTimeFormatter MOMENT = DateTimeFormatter.ofPattern(DateUtil.ISO_8601);

    /**
     * @param name   what the table is called, for a user without a menu of it
     * @param total  the column added up, null for a count
     * @param where  the conditions that read as words
     * @param days   how many days back the date condition reaches, null without one
     * @param value  the number, of a list how many records it is out of; null when the table cannot tell
     * @param before the number of as many days before those, null when there is nothing to compare
     */
    public record Answer(String name, String total, List<String> where, Integer days, Object value, Object before, List<Column> columns, List<List<Cell>> rows) {
    }

    public record Column(String title, ViewType type) {
    }

    public record Cell(Object value, String color) {
    }

    @Resource
    private EruptService eruptService;

    @Resource
    private EruptUserService eruptUserService;

    @Resource
    private EruptWidgetService eruptWidgetService;

    @Override
    public String code() {
        return "upms.data";
    }

    @Override
    public String name() {
        return "home.widget.data";
    }

    @Override
    public String desc() {
        return "home.widget.desc.data";
    }

    @Override
    public String icon() {
        return "fa fa-table";
    }

    @Override
    public String module() {
        return "data";
    }

    @Override
    public Kind kind() {
        return Kind.DATA;
    }

    @Override
    public Size size() {
        return new Size(6, 2);
    }

    @Override
    public int sort() {
        return -1;
    }

    @Override
    public Class<DataConfig> config() {
        return DataConfig.class;
    }

    // the erupts a tile can be made of: on a menu of the user's, and queried here (a cloud node's are not)
    public List<String> tables() {
        Map<String, Boolean> menus = eruptUserService.getEruptMenuValuesMap();
        return EruptCoreService.getErupts().stream().filter(it -> menus.containsKey(it.getEruptName().toLowerCase()) && it.getErupt().power().query())
                .map(EruptModel::getEruptName).toList();
    }

    @Override
    public DataConfig allowed(DataConfig config) {
        // set up with no table yet, or a table that is gone: a tile without settings to be taken away by anyone
        EruptModel erupt = model(config.getErupt());
        if (null == erupt) return new DataConfig();
        if (null == eruptUserService.getEruptMenuByValue(config.getErupt())) return null;
        config.setFilters(config.getFilters().stream().map(it -> {
            if (EruptUtil.searchable(erupt.getEruptFieldMap().get(it.getKey()))) return it;
            Filter denied = new Filter();
            denied.setKey(it.getKey());
            denied.setDenied(true);
            return denied;
        }).toList());
        return config;
    }

    @Override
    public Object data(DataConfig config) {
        if (null != model(config.getErupt()) && null == eruptUserService.getEruptMenuByValue(config.getErupt())) throw refused("widget.table_denied");
        return this.given(config, null);
    }

    @Override
    public DataConfig outline(DataConfig config) {
        DataConfig outline = new DataConfig();
        outline.setShow(config.getShow());
        return outline;
    }

    @Override
    public Object given(DataConfig config, DataConfig asked) {
        EruptModel erupt = model(config.getErupt());
        if (null == erupt) throw refused("widget.table_gone");
        // the table becomes the current erupt, which is where the power and scope handlers read it from
        MetaContext.register(new MetaErupt(erupt.getEruptName(), erupt.getEruptName()));
        return eruptWidgetService.queued(() -> this.answer(erupt, config));
    }

    private Answer answer(EruptModel erupt, DataConfig config) {
        List<Filter> rolling = config.getFilters().stream().filter(it -> null != it.getDays()).toList();
        Integer days = 1 == rolling.size() ? rolling.get(0).getDays() : null;
        Map<String, Shown> views = views(erupt);
        Shown total = null == config.getTotal() ? null : Optional.ofNullable(views.get(config.getTotal()))
                .filter(it -> View.Statistic.NONE != it.view().statistic()).orElseThrow(() -> refused("widget.total_denied"));
        boolean list = Show.LIST == config.getShow();
        List<Shown> shown = !list ? List.of() : (null == config.getColumns() || config.getColumns().isEmpty()
                ? views.values().stream().filter(it -> it.view().show() && !CODED.contains(it.field().getEruptField().edit().type())).limit(COLUMNS)
                : config.getColumns().stream().map(views::get).filter(Objects::nonNull)).toList();
        Page page = null;
        Object value;
        if (list) {
            page = this.page(erupt, config, 0, Math.max(1, Math.min(MAX_ROWS, config.getRows())));
            value = page.getTotal();
        } else value = this.number(erupt, config, 0);
        return new Answer(I18nTranslate.$translate(erupt.getErupt().name()), list || null == total ? null : total.column().title(),
                config.getFilters().stream().map(it -> words(erupt, it)).filter(StringUtils::isNotBlank).toList(), days, value,
                list || null == days ? null : this.number(erupt, config, days),
                shown.stream().map(Shown::column).toList(), null == page || null == page.getList() ? List.of() : rows(erupt, shown, page, config.getRows()));
    }

    // back: how many days before the ones asked for
    private Object number(EruptModel erupt, DataConfig config, int back) {
        if (null == config.getTotal()) return this.page(erupt, config, back, 1).getTotal();
        TableQuery query = new TableQuery();
        query.setCondition(conditions(erupt, config, back));
        return eruptService.getEruptAggregate(erupt, query).get(config.getTotal());
    }

    private Page page(EruptModel erupt, DataConfig config, int back, int size) {
        TableQuery query = new TableQuery();
        query.setPageIndex(1);
        query.setPageSize(size);
        query.setCondition(conditions(erupt, config, back));
        return eruptService.getEruptData(erupt, query, null);
    }

    private static List<Condition> conditions(EruptModel erupt, DataConfig config, int back) {
        List<Condition> conditions = config.getFilters().stream().map(it -> new Condition(it.getKey(), null == it.getDays() ? it.getValue() : days(it.getDays(), back),
                null == it.getDays() ? it.getExpression() : QueryExpression.RANGE)).collect(Collectors.toCollection(ArrayList::new));
        // what the table's page would drop
        if (config.getFilters().stream().anyMatch(Filter::isDenied) || EruptUtil.geneEruptSearchCondition(erupt, conditions).size() < conditions.size()) {
            throw refused("widget.filter_denied");
        }
        return conditions;
    }

    // written as the search bar writes a range of days
    private static List<String> days(int days, int back) {
        if (days < 1 || days > MAX_DAYS) throw refused("widget.filter_denied");
        LocalDate last = LocalDate.now().minusDays(back);
        return List.of(last.minusDays(days - 1L).atStartOfDay().format(MOMENT), last.atTime(LocalTime.MAX).format(MOMENT));
    }

    // a view and the field it is of. What it is called and drawn as is only told while its field is the one last
    // asked for (ProxyContext), so it is kept from then
    private record Shown(EruptFieldModel field, View view, String key, Column column) {
    }

    // what the table's page has columns for, for this user, in its order
    private static Map<String, Shown> views(EruptModel erupt) {
        return erupt.getEruptFieldModels().stream().flatMap(field -> Stream.of(field.getEruptField().views()).filter(it -> DRAWN.contains(it.type()))
                .map(it -> new Shown(field, it, it.column().isEmpty() ? field.getFieldName() : field.getFieldName() + "_" + it.column().replace(EruptConst.DOT, "_"),
                        new Column(it.title(), it.type()))))
                .collect(Collectors.toMap(Shown::key, it -> it, (a, b) -> a, LinkedHashMap::new));
    }

    private static List<List<Cell>> rows(EruptModel erupt, List<Shown> shown, Page page, int rows) {
        Map<String, Map<String, VLModel>> choices = new HashMap<>();
        shown.forEach(it -> choices.put(it.key(), it.view().column().isEmpty() ? choices(erupt, it.field()) : Map.of()));
        // a table that pages in the browser answers with more than it was asked for
        return page.getList().stream().limit(rows).map(row -> shown.stream().map(it -> {
            Object value = row.get(it.key());
            VLModel choice = null == value ? null : choices.get(it.key()).get(value.toString());
            return null == choice ? new Cell(value instanceof Boolean yes ? yes(it.field().getEruptField().edit(), yes) : value, null) : new Cell(choice.getLabel(), choice.getColor());
        }).toList()).toList();
    }

    private static Map<String, VLModel> choices(EruptModel erupt, EruptFieldModel field) {
        return switch (field.getEruptField().edit().type()) {
            case CHOICE -> EruptUtil.getChoiceList(erupt, field).stream().collect(Collectors.toMap(VLModel::getValue, it -> it, (a, b) -> a));
            default -> Map.of();
        };
    }

    private static String yes(Edit edit, boolean yes) {
        return I18nTranslate.$translate(yes ? edit.boolType().trueText() : edit.boolType().falseText());
    }

    // a condition said in the words of its value, to name the tile by; null for one that would read as something else
    private static String words(EruptModel erupt, Filter filter) {
        EruptFieldModel field = erupt.getEruptFieldMap().get(filter.getKey());
        Edit edit = field.getEruptField().edit();
        if (null != filter.getDays() || null == filter.getValue() || null != filter.getExpression()
                && QueryExpression.EQ != filter.getExpression() && QueryExpression.IN != filter.getExpression() && QueryExpression.LIKE != filter.getExpression()) return null;
        Collection<?> values = filter.getValue() instanceof Collection<?> many ? many : List.of(filter.getValue());
        return switch (edit.type()) {
            case CHOICE -> {
                Map<String, VLModel> choices = choices(erupt, field);
                yield values.stream().map(String::valueOf).map(it -> choices.containsKey(it) ? choices.get(it).getLabel() : it).collect(Collectors.joining(" / "));
            }
            case REFERENCE_TABLE -> labels(values, edit.referenceTableType().label());
            case REFERENCE_TREE -> labels(values, edit.referenceTreeType().label());
            case BOOLEAN -> edit.title() + " " + yes(edit, Boolean.parseBoolean(filter.getValue().toString()));
            case NUMBER, SLIDER, RATE -> edit.title() + " " + values.stream().map(String::valueOf).collect(Collectors.joining(" / "));
            case DATE -> null;
            default -> values.stream().map(String::valueOf).collect(Collectors.joining(" / "));
        };
    }

    private static String labels(Collection<?> values, String label) {
        return values.stream().map(it -> it instanceof Map<?, ?> picked ? picked.get(label) : it).filter(Objects::nonNull).map(String::valueOf).collect(Collectors.joining(" / "));
    }

    private static EruptModel model(String erupt) {
        return null == erupt ? null : EruptCoreService.getErupt(erupt);
    }

    private static EruptWidgetService.Refused refused(String key) {
        return new EruptWidgetService.Refused(I18nTranslate.$translate(key));
    }

}
