package com.loomai.control.access;

import java.util.List;

public record RoleView(String code, String label, String description,
                       List<String> assignableScopes, List<String> actions) {
    public static RoleView of(PlatformRole role) {
        return new RoleView(role.code(), role.label(), role.description(),
                role.assignableScopes().stream().map(Enum::name).sorted().toList(),
                role.actions().stream().sorted().toList());
    }
}
