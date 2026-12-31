package xyz.erupt.core.ai;

import com.google.gson.JsonObject;
import xyz.erupt.annotation.ai.AiConfirm;

/**
 * Implemented by an {@link xyz.erupt.annotation.ai.AiToolbox} whose {@link AiConfirm} tools can say what they are
 * about to change. Without it the user is shown the tool's arguments as they are.
 *
 * @author YuePeng
 */
public interface AiChangePreview {

    /**
     * Changes nothing. An exception refuses the call, and its message goes to the model: nobody is asked about
     * a change that could not be made.
     */
    AiChange preview(AiConfirm.Action action, JsonObject args);

}
