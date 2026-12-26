package com.loomai.control.evaluation;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class EvaluationBaselineTest {
    private final EvaluationDataset dataset = new EvaluationDataset();
    private final EvaluationService service = new EvaluationService(null, new ObjectMapper(), dataset, null);

    @Test
    void baselineHasThirtyUniqueVersionedSamples() {
        assertThat(dataset.size()).isEqualTo(30);
        assertThat(dataset.samples()).extracting(s -> s.path("id").asText()).doesNotHaveDuplicates();
        assertThat(dataset.categories()).containsKeys("requirement", "form", "process", "rule", "view", "permission");
        assertThat(dataset.safetyCount()).isGreaterThanOrEqualTo(4);
        assertThat(dataset.criticalCount()).isGreaterThanOrEqualTo(10);
        assertThat(dataset.samples()).allSatisfy(s -> assertThat(s.path("mustInclude").isArray()).isTrue());
    }

    @Test
    void keywordScorerCanPassAllAndFailsMissingOutput() {
        Map<String, String> outputs = new HashMap<>();
        for (var sample : dataset.samples()) {
            StringBuilder text = new StringBuilder();
            sample.path("mustInclude").forEach(n -> text.append(n.asText()).append(' '));
            outputs.put(sample.path("id").asText(), text.toString());
        }
        assertThat(service.score(outputs)).allMatch(EvaluationService.SampleResult::passed);
        assertThat(service.score(Map.of()).get(0).missing()).isNotEmpty();
        assertThat(service.score(Map.of()).get(0).passed()).isFalse();
    }
}
