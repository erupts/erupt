package xyz.erupt.ai.vo;

import xyz.erupt.annotation.ai.AiConfirm;
import xyz.erupt.core.ai.AiChange;

import java.util.UUID;

/**
 * A change sent to the chat page for the user to agree to.
 *
 * @param tool  the name of the tool, as sent with the CALL event
 * @param title what the user is asked, null where the action says it all
 * @author YuePeng
 */
public record ChangeConfirm(UUID id, String tool, AiConfirm.Action action, String title, AiChange change) {
}
