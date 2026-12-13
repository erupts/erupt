package xyz.erupt.revision.pojo;

import com.google.gson.JsonElement;
import com.google.gson.JsonPrimitive;
import com.google.gson.reflect.TypeToken;
import lombok.Getter;
import lombok.Setter;
import xyz.erupt.annotation.fun.FieldPowerHandler;
import xyz.erupt.core.config.GsonFactory;
import xyz.erupt.core.invoke.FieldPowerInvoke;
import xyz.erupt.revision.model.EruptRecordRevision;
import xyz.erupt.revision.model.RevisionOperation;

import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Map;

/**
 * Revision as sent to the record panel: the operator flattened and the changes parsed.
 */
@Getter
@Setter
public class RevisionVo {

    private Long id;

    private Integer version;

    private RevisionOperation operation;

    private Date createTime;

    private Long userId;

    private String userName;

    private String userAvatar;

    private List<FieldChange> changes;

    public static RevisionVo of(EruptRecordRevision revision) {
        RevisionVo vo = new RevisionVo();
        vo.setId(revision.getId());
        vo.setVersion(revision.getVersion());
        vo.setOperation(revision.getOperation());
        vo.setCreateTime(revision.getCreateTime());
        vo.setUserName(revision.getOperator());
        if (null != revision.getCreateUser()) {
            vo.setUserId(revision.getCreateUser().getId());
            vo.setUserAvatar(revision.getCreateUser().getAvatar());
            if (null == vo.getUserName()) vo.setUserName(revision.getCreateUser().getName());
        }
        vo.setChanges(visible(revision.getErupt(), parse(revision.getChanges())));
        return vo;
    }

    // The changes the current user may read. A history lists values as a list does and belongs to
    // one record as a detail does, so the stricter of the two scenes holds: a field hidden in
    // either is left out, values and all; one masked in either has both sides masked
    public static List<FieldChange> visible(String erupt, List<FieldChange> changes) {
        Map<String, Map<FieldPowerHandler.Scene, FieldPowerHandler.Access>> restrict = FieldPowerInvoke.restrict(erupt);
        if (restrict.isEmpty()) return changes;
        List<FieldChange> visible = new ArrayList<>();
        for (FieldChange change : changes) {
            Map<FieldPowerHandler.Scene, FieldPowerHandler.Access> scenes = restrict.getOrDefault(change.getField(), Map.of());
            FieldPowerHandler.Access access = FieldPowerHandler.Access.strict(scenes.get(FieldPowerHandler.Scene.LIST), scenes.get(FieldPowerHandler.Scene.DETAIL));
            if (FieldPowerHandler.Access.HIDDEN == access) continue;
            if (FieldPowerHandler.Access.MASKED == access) {
                change.setBefore(mask(change.getBefore()));
                change.setAfter(mask(change.getAfter()));
            }
            visible.add(change);
        }
        return visible;
    }

    private static JsonElement mask(JsonElement value) {
        if (null == value || value.isJsonNull()) return value;
        boolean text = value.isJsonPrimitive() && value.getAsJsonPrimitive().isString();
        return new JsonPrimitive((String) FieldPowerInvoke.mask(text ? value.getAsString() : value));
    }

    // the stored JSON carries explicit nulls; readers expect an absent side as Java null
    public static List<FieldChange> parse(String changes) {
        if (null == changes || changes.isEmpty()) return List.of();
        List<FieldChange> list = GsonFactory.getGson().fromJson(changes, new TypeToken<List<FieldChange>>() {
        }.getType());
        for (FieldChange change : list) {
            if (null != change.getBefore() && change.getBefore().isJsonNull()) change.setBefore(null);
            if (null != change.getAfter() && change.getAfter().isJsonNull()) change.setAfter(null);
        }
        return list;
    }
}
