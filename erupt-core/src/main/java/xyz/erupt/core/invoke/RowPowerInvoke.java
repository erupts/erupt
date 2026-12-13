package xyz.erupt.core.invoke;

import org.apache.commons.lang3.StringUtils;
import xyz.erupt.annotation.fun.RowPowerHandler;
import xyz.erupt.core.util.EruptSpringUtil;
import xyz.erupt.core.view.EruptModel;

import java.util.ArrayList;
import java.util.List;

/**
 * Row-level permissions, asked of every registered {@link RowPowerHandler}: a row has to meet the
 * condition of each of them.
 *
 * @author YuePeng
 * date 2026-12-06
 */
public class RowPowerInvoke {

    private static final List<Class<? extends RowPowerHandler>> handlers = new ArrayList<>();

    public static void register(Class<? extends RowPowerHandler> handler) {
        if (!handlers.contains(handler)) handlers.add(handler);
    }

    // the conditions the model's rows have to meet for the current user; a remote erupt's node restricts its own rows
    public static List<String> conditions(EruptModel eruptModel) {
        List<String> conditions = new ArrayList<>();
        if (eruptModel.isRemote()) return conditions;
        for (Class<? extends RowPowerHandler> handler : handlers) {
            String condition = EruptSpringUtil.getBean(handler).condition(eruptModel.getEruptName());
            if (StringUtils.isNotBlank(condition)) conditions.add(condition);
        }
        return conditions;
    }

}
