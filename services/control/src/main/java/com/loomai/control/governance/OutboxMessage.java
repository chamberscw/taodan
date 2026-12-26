package com.loomai.control.governance;

import com.fasterxml.jackson.databind.JsonNode;

import java.util.UUID;

public record OutboxMessage(UUID id, UUID tenantId, String aggregateType, UUID aggregateId,
                            String eventType, JsonNode payload, int attemptCount) {}
