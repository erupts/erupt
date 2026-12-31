package xyz.erupt.ai.constants;

public enum SseEvent {

    CALL,
    TOKEN,
    DONE,
    // The chat was renamed (a title generated from its first message); data is the new title
    TITLE,
    // A tool is about to change data and waits for the user; data is a ChangeConfirm
    CONFIRM,
    // It waits no more; data is the ConfirmAnswer
    CONFIRMED

}
