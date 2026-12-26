package com.loomai.control.requirement;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import java.util.List;

public record CreateRequirementRequest(
        @NotBlank @Size(min = 10, max = 2000) String sourceText,
        @Size(max = 20) List<@NotBlank String> sourceAttachments
) {}
