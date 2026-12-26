package com.loomai.control.change;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;

import java.util.List;
import java.util.UUID;

public record ApplyRequest(
        @NotNull Long baseRevision,
        @NotEmpty List<@Valid GroupDecision> groupDecisions
) {
    public record GroupDecision(@NotNull UUID groupId, @NotNull String decision) {}
}
