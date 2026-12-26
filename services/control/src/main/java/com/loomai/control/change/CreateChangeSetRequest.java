package com.loomai.control.change;

import com.fasterxml.jackson.databind.JsonNode;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.util.List;
import java.util.UUID;

public record CreateChangeSetRequest(
        @NotBlank @Size(max = 4000) String intent,
        @NotNull @Min(0) Long baseRevision,
        @NotEmpty @Size(max = 200) List<@Valid ChangeOperationInput> operations
) {
    public record ChangeOperationInput(
            @NotNull UUID artifactId,
            @NotBlank String op,
            @NotBlank String path,
            JsonNode value,
            JsonNode preconditions
    ) {}
}
