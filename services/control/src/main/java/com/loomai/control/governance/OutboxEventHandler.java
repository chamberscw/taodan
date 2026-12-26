package com.loomai.control.governance;

/** In-process consumer for an outbox event. The worker commits the status only after handle() returns. */
public interface OutboxEventHandler {
    boolean supports(String eventType);
    void handle(OutboxMessage message);
}
