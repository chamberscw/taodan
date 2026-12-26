package com.loomai.control.evaluation;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Loads the versioned 30-case baseline. Dataset is immutable classpath data, not tenant data. */
@Component
public class EvaluationDataset {
    public static final String KEY = "baseline-30";
    public static final String VERSION = "v0.1";
    private final ObjectMapper json;
    private final List<JsonNode> samples;

    public EvaluationDataset() {
        this(new ObjectMapper());
    }

    public EvaluationDataset(ObjectMapper json) {
        this.json = json;
        this.samples = load();
    }

    private List<JsonNode> load() {
        List<JsonNode> rows = new ArrayList<>();
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(
                new ClassPathResource("eval/baseline-30.jsonl").getInputStream(), StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) {
                if (!line.isBlank()) rows.add(json.readTree(line));
            }
        } catch (IOException e) {
            throw new IllegalStateException("Cannot load evaluation baseline", e);
        }
        return List.copyOf(rows);
    }

    public List<JsonNode> samples() { return samples; }
    public int size() { return samples.size(); }
    public Map<String, Integer> categories() {
        Map<String, Integer> counts = new LinkedHashMap<>();
        for (JsonNode s : samples) counts.merge(s.path("category").asText("unknown"), 1, Integer::sum);
        return counts;
    }
    public int safetyCount() { return (int) samples.stream().filter(s -> s.path("safety").asBoolean(false)).count(); }
    public int criticalCount() { return (int) samples.stream().filter(s -> "critical".equals(s.path("severity").asText())).count(); }
    public JsonNode asJson() { return json.valueToTree(samples); }
    public ObjectMapper mapper() { return json; }
}
