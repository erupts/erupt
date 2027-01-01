package xyz.erupt.ai.resume;

import lombok.Getter;
import lombok.Setter;

/**
 * Ownership and lifetime metadata of a generation. Kept in the event store so a reconnect
 * can verify that the generation belongs to the current logged-in user and chat session.
 * {@code truncated} is set when a hard cache cap stopped the generation before completion.
 */
@Getter
public final class GenerationRecord {

    private final String generationId;

    private final Long chatId;

    private final Long userId;

    private final long createdAtMillis;

    @Setter
    private volatile boolean truncated;

    public GenerationRecord(String generationId, Long chatId, Long userId, long createdAtMillis) {
        this.generationId = generationId;
        this.chatId = chatId;
        this.userId = userId;
        this.createdAtMillis = createdAtMillis;
    }

}
