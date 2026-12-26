package com.loomai.control.engine;

import com.loomai.control.common.ApiException;
import org.slf4j.MDC;
import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Engine Adapter v0 capability registry — the only advertised surface; unknown capabilities fail explicitly. */
@Component
public class EngineCapabilityRegistry {
    public record Capability(String engine, String label, String engineVersion, List<String> operations,
                             String artifactKind) {}

    private final Map<String, Capability> capabilities = new LinkedHashMap<>();

    public EngineCapabilityRegistry() {
        register("form", "FormDef", "0.1.0", "form", List.of("validate", "compile", "simulate"));
        register("rule", "RuleSet", "0.1.0", "rule", List.of("validate", "compile", "simulate"));
        register("process", "ProcessDef", "0.1.0", "process", List.of("validate", "compile"));
        register("view", "ViewDef", "0.1.0", "view", List.of("validate", "compile"));
        register("permission", "PermissionPolicy", "0.1.0", "permission", List.of("validate", "compile", "simulate"));
        register("testcase", "TestCase", "0.1.0", "testcase", List.of("validate", "compile"));
    }

    private void register(String engine, String artifactKind, String version, String legacyKind, List<String> ops) {
        capabilities.put(engine, new Capability(engine, artifactKind, version, ops, legacyKind));
    }

    public List<Capability> list() { return List.copyOf(capabilities.values()); }

    public Capability require(String engine) {
        Capability capability = capabilities.get(engine == null ? "" : engine.trim().toLowerCase());
        if (capability == null) {
            throw new ApiException(org.springframework.http.HttpStatus.UNPROCESSABLE_ENTITY,
                    "ENGINE_NOT_SUPPORTED", "No Engine Adapter capability registered for " + engine, false,
                    Map.of("engine", engine, "supported", capabilities.keySet(), "traceId", traceId()));
        }
        return capability;
    }

    public void requireOperation(Capability capability, String operation) {
        if (!capability.operations().contains(operation)) {
            throw new ApiException(org.springframework.http.HttpStatus.UNPROCESSABLE_ENTITY,
                    "ENGINE_OPERATION_UNSUPPORTED",
                    capability.engine() + " adapter does not declare operation " + operation, false,
                    Map.of("engine", capability.engine(), "operation", operation,
                            "supported", capability.operations(), "traceId", traceId()));
        }
    }

    public static String traceId() {
        String id = MDC.get("traceId");
        return id == null ? "" : id;
    }
}
