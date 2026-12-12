package xyz.erupt.config.proxy;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.springframework.stereotype.Component;
import xyz.erupt.annotation.fun.DataProxy;
import xyz.erupt.config.boot.ConfigValues;
import xyz.erupt.config.model.ConfigItem;
import xyz.erupt.config.model.ConfigProfile;
import xyz.erupt.config.service.EruptConfigService;
import xyz.erupt.config.view.ConfigValueHtml;
import xyz.erupt.core.context.OldEntityTL;
import xyz.erupt.core.exception.EruptWebApiRuntimeException;
import xyz.erupt.core.i18n.I18nTranslate;
import xyz.erupt.core.util.DateUtil;
import xyz.erupt.jpa.dao.EruptDao;
import xyz.erupt.linq.lambda.LambdaSee;

import java.math.BigDecimal;
import java.time.format.DateTimeFormatter;
import java.util.Collection;
import java.util.Map;
import java.util.Set;
import java.util.function.Supplier;

/**
 * One key per profile, the value kept the way the application reads its type,
 * secrets masked wherever text leaves the server, and the running values refreshed on every write.
 *
 * @author YuePeng
 */
@Component
public class ConfigItemDataProxy implements DataProxy<ConfigItem> {

    // Editors that can show the mask in place of a secret; the others (number, date, file...) have no way to
    private static final Set<String> MASKABLE = Set.of(ConfigValues.STRING, ConfigValues.PASSWORD, ConfigValues.TEXT, ConfigValues.LIST,
            ConfigValues.JSON, ConfigValues.YAML, ConfigValues.HTML);

    private final EruptDao eruptDao;

    private final EruptConfigService configService;

    public ConfigItemDataProxy(EruptDao eruptDao, EruptConfigService configService) {
        this.eruptDao = eruptDao;
        this.configService = configService;
    }

    @Override
    public void beforeAdd(ConfigItem item) {
        this.unique(item);
        this.store(item);
    }

    @Override
    public void beforeUpdate(ConfigItem item) {
        this.unique(item);
        this.store(item);
        // the mask posted back unchanged keeps the stored value; erupt's own PASSWORD handling already
        // drops its placeholder before we see it, which leaves the editor empty. The item is the managed
        // entity, already merged, so the previous value comes from erupt's snapshot of it
        if (ConfigItem.MASK.equals(item.getValue()) || (ConfigValues.PASSWORD.equals(item.getType()) && null == item.getValue())) {
            JsonElement previous = JsonParser.parseString(OldEntityTL.get()).getAsJsonObject().get(LambdaSee.field(ConfigItem::getValue));
            item.setValue(null == previous || previous.isJsonNull() ? null : previous.getAsString());
        }
    }

    // The control of the item's type has written the value; it is kept the way the application reads the type
    private void store(ConfigItem item) {
        String type = null == item.getType() ? ConfigValues.STRING : item.getType(), value = item.getValue();
        if (ConfigValues.PASSWORD.equals(type)) item.setSecret(true);
        if (ConfigItem.MASK.equals(value)) return;
        boolean blank = null == value || value.isBlank();
        switch (type) {
            case ConfigValues.NUMBER -> {
                if (!blank) item.setValue(this.read(() -> new BigDecimal(value.trim()).stripTrailingZeros().toPlainString(), "config.number_invalid"));
            }
            case ConfigValues.BOOLEAN -> item.setValue(String.valueOf(Boolean.parseBoolean(value)));
            case ConfigValues.KEY_VALUE -> {
                JsonElement map = blank ? new JsonObject() : ConfigValues.parseJson(value);
                if (null == map || !map.isJsonObject()) throw new EruptWebApiRuntimeException(I18nTranslate.$translate("config.json_invalid"));
                item.setValue(map.toString());
            }
            case ConfigValues.JSON -> {
                if (null == ConfigValues.parseJson(value)) throw new EruptWebApiRuntimeException(I18nTranslate.$translate("config.json_invalid"));
            }
            case ConfigValues.YAML -> {
                if (null == ConfigValues.parseYaml(value)) throw new EruptWebApiRuntimeException(I18nTranslate.$translate("config.yaml_invalid"));
            }
            // ISO, the way Spring binds them
            case ConfigValues.DATE -> item.setValue(blank ? null : this.read(() -> DateUtil.parseLocalDate(value).toString(), "config.date_invalid"));
            case ConfigValues.DATETIME -> item.setValue(blank ? null : this.read(() -> DateUtil.parseLocalDateTime(value).toString(), "config.date_invalid"));
            default -> {
            }
        }
    }

    private String read(Supplier<String> value, String invalid) {
        try {
            return value.get();
        } catch (RuntimeException e) {
            throw new EruptWebApiRuntimeException(I18nTranslate.$translate(invalid));
        }
    }

    // The form opens on the stored value, a secret on the mask; the control of the item's type shows it
    @Override
    public void editBehavior(ConfigItem item) {
        String type = null == item.getType() ? ConfigValues.STRING : item.getType();
        if (Boolean.TRUE.equals(item.getSecret()) && MASKABLE.contains(type)) item.setValue(ConfigItem.MASK);
        // the picker reads a date-time the way erupt writes one, not the ISO text Spring binds
        else if (ConfigValues.DATETIME.equals(type) && null != item.getValue() && !item.getValue().isBlank()) {
            item.setValue(DateUtil.parseLocalDateTime(item.getValue()).format(DateTimeFormatter.ofPattern(DateUtil.DATE_TIME.substring(0, 19))));
        }
    }

    private void unique(ConfigItem item) {
        long same = eruptDao.lambdaQuery(ConfigItem.class)
                .with(ConfigItem::getProfile).eq(ConfigProfile::getId, item.getProfile().getId()).with()
                .eq(ConfigItem::getKey, item.getKey()).ne(null != item.getId(), ConfigItem::getId, item.getId()).count();
        if (same > 0) throw new EruptWebApiRuntimeException(I18nTranslate.$translate("config.key_exists") + " → " + item.getKey());
    }

    @Override
    public void afterAdd(ConfigItem item) {
        configService.refresh();
    }

    @Override
    public void afterUpdate(ConfigItem item) {
        configService.refresh();
    }

    @Override
    public void afterDelete(ConfigItem item) {
        configService.refresh();
    }

    // The cell shows the value the way its type reads best; a secret shows the mask
    @Override
    public void afterFetch(Collection<Map<String, Object>> list) {
        String value = LambdaSee.field(ConfigItem::getValue);
        for (Map<String, Object> row : list) {
            row.put(value, ConfigValueHtml.render(String.valueOf(row.get(LambdaSee.field(ConfigItem::getType))),
                    null == row.get(value) ? null : String.valueOf(row.get(value)), Boolean.TRUE.equals(row.get(LambdaSee.field(ConfigItem::getSecret)))));
        }
    }

}
