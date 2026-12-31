package xyz.erupt.revision.tool;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import dev.langchain4j.agent.tool.P;
import dev.langchain4j.agent.tool.Tool;
import jakarta.annotation.Resource;
import org.springframework.stereotype.Component;
import xyz.erupt.annotation.ai.AiConfirm;
import xyz.erupt.annotation.ai.AiToolbox;
import xyz.erupt.core.ai.AiChange;
import xyz.erupt.core.ai.AiChangePreview;
import xyz.erupt.core.config.GsonFactory;
import xyz.erupt.core.i18n.I18nTranslate;
import xyz.erupt.core.service.EruptCoreService;
import xyz.erupt.core.exception.EruptWebApiRuntimeException;
import xyz.erupt.revision.model.RevisionOperation;
import xyz.erupt.revision.pojo.RevisionVo;
import xyz.erupt.revision.service.EruptRevisionService;
import xyz.erupt.upms.service.EruptUserService;

import java.util.List;

/**
 * Record history as AI tools: an agent that changes data can see what a record looked like before
 * and put it back. Reading asks for the model's menu, as the history panel does; a rollback goes
 * through the regular update pipeline and a restore through the regular add pipeline, so the edit
 * and add powers of the model are checked where they always are.
 *
 * @author YuePeng
 */
@AiToolbox
@Component
public class RevisionTools implements AiChangePreview {

    private static final String ERUPT_HINT = "Erupt model name the record belongs to";

    private static final String RECORD_HINT = "Primary key of the record";

    @Resource
    private EruptRevisionService eruptRevisionService;

    @Resource
    private EruptUserService eruptUserService;

    @Tool("List the revisions of one record, newest first: who changed it, when, the operation (ADD, UPDATE, DELETE) "
            + "and every field's value before and after. Works for a deleted record too.")
    public String listRecordRevisions(@P(ERUPT_HINT) String eruptName, @P(RECORD_HINT) String recordId) {
        eruptUserService.requireAiModel(eruptName);
        return GsonFactory.getGson().toJson(eruptRevisionService.list(eruptName, recordId));
    }

    @Tool("Undo one UPDATE revision of a record: every field that revision changed gets its earlier value back, "
            + "other fields keep their current value. The rollback is itself recorded as a new revision.")
    @AiConfirm(AiConfirm.Action.EDIT)
    public String rollbackRecordRevision(@P(ERUPT_HINT) String eruptName, @P(RECORD_HINT) String recordId,
                                         @P("Id of the revision to undo, from listRecordRevisions") Long revisionId) {
        eruptUserService.requireAiModel(eruptName);
        eruptRevisionService.rollback(eruptName, recordId, revisionId);
        return GsonFactory.getGson().toJson(eruptRevisionService.list(eruptName, recordId).get(0));
    }

    @Tool("Bring a deleted record back from its last revision. Returns the primary key it now has, "
            + "which differs from the old one when the key is generated.")
    @AiConfirm(AiConfirm.Action.ADD)
    public String restoreDeletedRecord(@P(ERUPT_HINT) String eruptName,
                                       @P("Primary key the record had before it was deleted") String recordId) {
        eruptUserService.requireAiModel(eruptName);
        return String.valueOf(eruptRevisionService.restore(eruptName, recordId));
    }

    private record Args(String eruptName, String recordId, Long revisionId) {
    }

    // both give a record what it held before the revision; the history leaves out what the user may not read
    @Override
    public AiChange preview(AiConfirm.Action action, JsonObject args) {
        Args it = GsonFactory.getGson().fromJson(args, Args.class);
        eruptUserService.requireAiModel(it.eruptName());
        boolean restore = AiConfirm.Action.ADD == action;
        List<RevisionVo> revisions = eruptRevisionService.list(it.eruptName(), it.recordId());
        RevisionVo revision = revisions.stream().filter(vo -> restore ? RevisionOperation.DELETE == vo.getOperation() : vo.getId().equals(it.revisionId()))
                .findFirst().orElseThrow(() -> new EruptWebApiRuntimeException(I18nTranslate.$translate("revision.not_found")));
        return new AiChange(I18nTranslate.$translate(EruptCoreService.getErupt(it.eruptName()).getErupt().name()), null,
                List.of(new AiChange.Row(it.recordId(), null)), revision.getChanges().stream().map(change ->
                new AiChange.Field(change.getField(), I18nTranslate.$translate(change.getTitle()), text(current(revisions, change.getField())), text(change.getBefore()))).toList(), null);
    }

    // what the last revision of a field left in it: others may have followed the one undone
    private static JsonElement current(List<RevisionVo> revisions, String field) {
        return revisions.stream().flatMap(it -> it.getChanges().stream()).filter(it -> field.equals(it.getField())).findFirst().orElseThrow().getAfter();
    }

    private static String text(JsonElement value) {
        if (null == value || value.isJsonNull()) return null;
        if (!value.isJsonObject()) return value.isJsonPrimitive() ? value.getAsString() : value.toString();
        JsonElement label = value.getAsJsonObject().get(EruptRevisionService.LABEL);
        return null == label ? value.toString() : label.getAsString();
    }

}
