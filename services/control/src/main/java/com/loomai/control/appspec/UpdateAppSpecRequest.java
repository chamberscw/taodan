package com.loomai.control.appspec;

import com.fasterxml.jackson.databind.JsonNode;

public record UpdateAppSpecRequest(JsonNode content) {}
