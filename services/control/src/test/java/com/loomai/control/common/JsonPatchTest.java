package com.loomai.control.common;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class JsonPatchTest {
    private final ObjectMapper json = new ObjectMapper();

    @Test
    void replaceAndAddField() throws Exception {
        JsonNode root = json.readTree("{\"spec\":{\"title\":\"Old\",\"fields\":[{\"key\":\"amount\"}]}}");
        JsonNode replaced = JsonPatch.apply(root, "replace", "/spec/title", json.getNodeFactory().textNode("New"));
        assertThat(replaced.at("/spec/title").asText()).isEqualTo("New");
        assertThat(root.at("/spec/title").asText()).isEqualTo("Old");

        JsonNode added = JsonPatch.apply(replaced, "add", "/spec/description", json.getNodeFactory().textNode("desc"));
        assertThat(added.at("/spec/description").asText()).isEqualTo("desc");
    }

    @Test
    void arrayAddRemoveAndMove() throws Exception {
        JsonNode root = json.readTree("{\"fields\":[{\"key\":\"a\"},{\"key\":\"b\"}]}");
        JsonNode added = JsonPatch.apply(root, "add", "/fields/1", json.readTree("{\"key\":\"x\"}"));
        assertThat(added.at("/fields/1/key").asText()).isEqualTo("x");
        JsonNode removed = JsonPatch.apply(added, "remove", "/fields/1", null);
        assertThat(removed.at("/fields/0/key").asText()).isEqualTo("a");
        assertThat(removed.at("/fields/1/key").asText()).isEqualTo("b");

        JsonNode moved = JsonPatch.move(root, "/fields/0", "/fields/1");
        assertThat(moved.at("/fields/0/key").asText()).isEqualTo("b");
        assertThat(moved.at("/fields/1/key").asText()).isEqualTo("a");
    }

    @Test
    void refusesMissingParentAndOutOfRangeIndex() throws Exception {
        JsonNode root = json.readTree("{\"spec\":{}}");
        assertThatThrownBy(() -> JsonPatch.apply(root, "replace", "/missing/title", json.getNodeFactory().textNode("x")))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> JsonPatch.apply(root, "add", "/spec/fields/3", json.getNodeFactory().textNode("x")))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
