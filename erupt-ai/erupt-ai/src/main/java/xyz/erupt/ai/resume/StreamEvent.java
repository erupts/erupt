package xyz.erupt.ai.resume;

import lombok.Getter;
import xyz.erupt.ai.constants.SseEvent;
import xyz.erupt.ai.vo.SseBody;

/**
 * One cached SSE event of a generation. {@code seq} starts at 1 and increases strictly
 * by one; it is emitted as the SSE {@code id} field so EventSource clients can reconnect
 * with {@code Last-Event-ID}.
 */
@Getter
public final class StreamEvent {

    private final String generationId;

    private final long seq;

    private final SseEvent event;

    private final String data;

    private final long timestampMillis;

    public StreamEvent(String generationId, long seq, SseEvent event, String data, long timestampMillis) {
        this.generationId = generationId;
        this.seq = seq;
        this.event = event;
        this.data = data;
        this.timestampMillis = timestampMillis;
    }

    public SseBody toSseBody() {
        SseBody body = new SseBody(event, data);
        body.setGenerationId(generationId);
        return body;
    }

    public boolean isTerminal() {
        return event == SseEvent.DONE;
    }

}
