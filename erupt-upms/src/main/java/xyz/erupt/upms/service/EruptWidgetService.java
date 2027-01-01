package xyz.erupt.upms.service;

import com.google.gson.Gson;
import com.google.gson.JsonObject;
import com.zaxxer.hikari.HikariDataSource;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.Resource;
import lombok.SneakyThrows;
import org.apache.commons.lang3.StringUtils;
import org.hibernate.engine.spi.SharedSessionContractImplementor;
import org.springframework.beans.BeanUtils;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.orm.jpa.EntityManagerFactoryUtils;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import xyz.erupt.annotation.Erupt;
import xyz.erupt.core.config.GsonFactory;
import xyz.erupt.core.exception.EruptWebApiRuntimeException;
import xyz.erupt.core.i18n.I18nTranslate;
import xyz.erupt.core.service.EruptCoreService;
import xyz.erupt.core.util.EruptUtil;
import xyz.erupt.core.view.EruptBuildModel;
import xyz.erupt.core.view.EruptModel;
import xyz.erupt.core.view.R;
import xyz.erupt.core.widget.EruptWidget;
import xyz.erupt.core.widget.EruptWidgetProvider;
import xyz.erupt.jpa.dao.EruptDao;
import xyz.erupt.upms.vo.WidgetTile;
import xyz.erupt.upms.vo.WidgetVo;
import xyz.erupt.upms.widget.DataConfig;

import javax.sql.DataSource;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * The widgets every module offers ({@link EruptWidget}), narrowed to what the current user may see.
 * Where they are placed is {@link EruptBoardService}'s.
 *
 * @author YuePeng
 * date 2026/12/30
 */
@Service
public class EruptWidgetService {

    // how long a tile waits for its turn before it is told to come back
    private static final int PATIENCE = 5;

    private final Gson gson = GsonFactory.getGson();

    @Resource
    private ObjectProvider<EruptWidget<?>> widgets;

    @Resource
    private ObjectProvider<EruptWidgetProvider> providers;

    @Resource
    private EruptUserService eruptUserService;

    @Resource
    private EruptDao eruptDao;

    @Resource
    private DataSource dataSource;

    private Semaphore turns;

    // a third of the connections everybody's pages live on, however many boards are open
    @PostConstruct
    @SneakyThrows
    public void init() {
        int pool = dataSource.isWrapperFor(HikariDataSource.class) ? dataSource.unwrap(HikariDataSource.class).getMaximumPoolSize() : 10;
        turns = new Semaphore(Math.max(1, pool / 3), true);
    }

    public List<WidgetVo> list() {
        return this.list(Set.of());
    }

    // those the user may place, and those of the given codes that stand on the home page
    List<WidgetVo> list(Set<String> given) {
        return this.all().filter(it -> this.visible(it) || given.contains(it.code()) && it.offered()).sorted(Comparator.comparingInt(EruptWidget::sort))
                .map(it -> this.visible(it) ? WidgetVo.of(it, form(it), false) : WidgetVo.of(it, null, true)).toList();
    }

    // a widget the user may not see answers like one that does not exist
    public Object data(String code, JsonObject config) {
        // those written in code first: asking for the others takes a connection, which one waiting for its turn must not hold
        EruptWidget<?> widget = Stream.<Supplier<Stream<? extends EruptWidget<?>>>>of(widgets::stream, this::provided).flatMap(Supplier::get)
                .filter(it -> it.code().equals(code) && this.visible(it)).findFirst().orElseThrow(EruptWidgetService::unknown);
        return data(widget, config);
    }

    private <C> Object data(EruptWidget<C> widget, JsonObject config) {
        return widget.data(this.settings(widget, config));
    }

    /**
     * Runs a tile's query on the system's own connections in its turn. Boards refresh by themselves: without this,
     * enough of them open at once would leave no connection to sign in with.
     */
    @SneakyThrows
    public <T> T queued(Supplier<T> query) {
        this.disconnect();
        if (!turns.tryAcquire(PATIENCE, TimeUnit.SECONDS)) throw new EruptWebApiRuntimeException(I18nTranslate.$translate("widget.busy"));
        try {
            return query.get();
        } finally {
            turns.release();
        }
    }

    // With open-in-view the session of a request keeps the connection it read anything with: not while it waits here.
    // It takes another when it reads again
    private void disconnect() {
        if (TransactionSynchronizationManager.isActualTransactionActive()) return;
        Optional.ofNullable(EntityManagerFactoryUtils.getTransactionalEntityManager(eruptDao.getEntityManager().getEntityManagerFactory()))
                .ifPresent(it -> it.unwrap(SharedSessionContractImplementor.class).getJdbcCoordinator().getLogicalConnection().manualDisconnect());
    }

    // every widget there is, whoever may see it
    Map<String, EruptWidget<?>> known() {
        return this.all().collect(Collectors.toMap(EruptWidget::code, Function.identity(), (a, b) -> a));
    }

    // whether the modules here have what the tile shows
    boolean offers(EruptWidget<?> widget, WidgetTile tile) {
        return null != widget && (DataConfig.class != widget.config() || null == tile.getConfig()
                || null != EruptCoreService.getErupt(gson.fromJson(tile.getConfig(), DataConfig.class).getErupt()));
    }

    // the tile as the current user may be sent it, null when it is not theirs to see
    WidgetTile seen(EruptWidget<?> widget, WidgetTile tile) {
        return this.visible(widget) ? this.allowed(widget, tile) : null;
    }

    private <C> WidgetTile allowed(EruptWidget<C> widget, WidgetTile tile) {
        if (null == widget.config() || null == tile.getConfig()) return tile;
        C config = widget.allowed(gson.fromJson(tile.getConfig(), widget.config()));
        return null == config ? null : tile.with(gson.toJsonTree(config).getAsJsonObject());
    }

    // a tile of the home page, as it is sent to a user who may not see it
    <C> WidgetTile given(EruptWidget<C> widget, WidgetTile tile) {
        if (!widget.offered()) return null;
        WidgetTile given = tile.with(null == widget.config() || null == tile.getConfig() ? null : gson.toJsonTree(widget.outline(this.read(widget, tile.getConfig()))).getAsJsonObject());
        given.setGiven(true);
        return given;
    }

    // its data: of the settings it was saved with, whatever the browser sends
    <C> Object given(EruptWidget<C> widget, WidgetTile tile, JsonObject asked) {
        if (!widget.offered()) throw unknown();
        return widget.given(this.read(widget, tile.getConfig()), null == asked ? null : this.read(widget, asked));
    }

    // whether the current user is sent all of the tile's settings
    boolean whole(EruptWidget<?> widget, WidgetTile tile) {
        WidgetTile seen = this.seen(widget, tile);
        // written out alike before they are compared: a field the settings gained since is no difference
        return null != seen && (seen == tile || gson.toJson(gson.fromJson(tile.getConfig(), widget.config())).equals(gson.toJson(seen.getConfig())));
    }

    // what a tile was set up with, refused when the fields of the form do not take it
    <C> C settings(EruptWidget<C> widget, JsonObject config) {
        Class<C> type = widget.config();
        if (null != type && null != config && type.isAnnotationPresent(Erupt.class)) {
            R<Void> checked = EruptUtil.validateEruptValue(EruptCoreService.getErupt(type.getSimpleName()), config);
            if (!checked.isSuccess()) throw new Refused(checked.getMessage());
        }
        return this.read(widget, config);
    }

    private <C> C read(EruptWidget<C> widget, JsonObject config) {
        Class<C> type = widget.config();
        return null == type ? null : null == config ? BeanUtils.instantiateClass(type) : gson.fromJson(config, type);
    }

    /**
     * What a tile is set up with cannot be answered: asking again brings the same, setting it up otherwise helps.
     */
    public static class Refused extends EruptWebApiRuntimeException {

        public Refused(String message) {
            super(message);
        }

    }

    static EruptWebApiRuntimeException unknown() {
        return new EruptWebApiRuntimeException(I18nTranslate.$translate("Widget not found"));
    }

    private EruptBuildModel form(EruptWidget<?> widget) {
        return Optional.ofNullable(widget.config()).filter(it -> it.isAnnotationPresent(Erupt.class)).map(it -> {
            EruptBuildModel form = new EruptBuildModel();
            EruptModel model = EruptCoreService.getEruptView(it.getSimpleName());
            // what a tile is asked with before anything is set: the form opens with the same
            JsonObject initial = gson.toJsonTree(BeanUtils.instantiateClass(it)).getAsJsonObject();
            model.getEruptFieldModels().forEach(field -> field.setValue(initial.get(field.getFieldName())));
            form.setEruptModel(model);
            return form;
        }).orElse(null);
    }

    private Stream<EruptWidget<?>> all() {
        return Stream.concat(widgets.stream(), this.provided());
    }

    private Stream<EruptWidget<?>> provided() {
        return providers.stream().flatMap(it -> it.widgets().stream());
    }

    private boolean visible(EruptWidget<?> widget) {
        return widget.offered() && (StringUtils.isBlank(widget.menu()) || null != eruptUserService.getEruptMenuByValue(widget.menu()));
    }

}
