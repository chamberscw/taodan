package com.loomai.control.access;

import java.util.List;
import java.util.UUID;

public record EffectiveAccessView(UUID userId, UUID projectId, List<String> roles, List<String> actions) {}
