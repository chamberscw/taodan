package com.loomai.control.access;

import java.util.List;

public record AccessDecision(boolean allowed, String reason, String message, List<String> matchedRoles) {}
