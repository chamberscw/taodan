package com.loomai.control.common;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.util.ArrayList;
import java.util.List;

/**
 * RFC 6902 subset used by the low-code ChangeSet slice:
 * add / replace / remove / move on JSON Pointer paths. It does not implement
 * copy/test and intentionally does not create missing parents.
 */
public final class JsonPatch {
    private JsonPatch() {}

    public static JsonNode apply(JsonNode root, String op, String path, JsonNode value) {
        if (root == null || !root.isContainerNode()) {
            throw new IllegalArgumentException("Patch root must be a JSON object or array");
        }
        JsonNode working = root.deepCopy();
        List<String> tokens = tokens(path);
        JsonNode patchValue = value == null ? com.fasterxml.jackson.databind.node.NullNode.instance : value;
        switch (op) {
            case "add" -> add(working, tokens, patchValue);
            case "replace" -> replace(working, tokens, patchValue);
            case "remove" -> remove(working, tokens);
            default -> throw new IllegalArgumentException("Unsupported patch operation (use move(from,to) for move): " + op);
        }
        return working;
    }

    public static JsonNode move(JsonNode root, String fromPath, String toPath) {
        JsonNode working = root.deepCopy();
        List<String> from = tokens(fromPath);
        JsonNode moved = read(working, from);
        remove(working, from);
        add(working, tokens(toPath), moved);
        return working;
    }

    private static void add(JsonNode root, List<String> tokens, JsonNode value) {
        Parent parent = parent(root, tokens);
        String last = last(tokens);
        if (parent.node.isArray()) {
            ArrayNode list = (ArrayNode) parent.node;
            if ("-".equals(last)) {
                list.add(value);
            } else {
                int index = index(last, list.size());
                list.insert(index, value);
            }
        } else {
            ((ObjectNode) parent.node).set(last, value);
        }
    }

    private static void replace(JsonNode root, List<String> tokens, JsonNode value) {
        Parent parent = parent(root, tokens);
        String last = last(tokens);
        if (parent.node.isArray()) {
            ArrayNode list = (ArrayNode) parent.node;
            int index = index(last, list.size() - 1);
            list.set(index, value);
        } else {
            ObjectNode object = (ObjectNode) parent.node;
            if (!object.has(last)) throw new IllegalArgumentException("replace target does not exist: " + last);
            object.set(last, value);
        }
    }

    private static void remove(JsonNode root, List<String> tokens) {
        Parent parent = parent(root, tokens);
        String last = last(tokens);
        if (parent.node.isArray()) {
            ArrayNode list = (ArrayNode) parent.node;
            list.remove(index(last, list.size() - 1));
        } else {
            ObjectNode object = (ObjectNode) parent.node;
            if (object.remove(last) == null) throw new IllegalArgumentException("remove target does not exist: " + last);
        }
    }

    private static JsonNode read(JsonNode root, List<String> tokens) {
        JsonNode current = root;
        for (String token : tokens) {
            if (current.isArray()) {
                current = current.get(index(token, current.size() - 1));
            } else if (current.isObject()) {
                current = current.get(token);
            } else {
                current = null;
            }
            if (current == null) throw new IllegalArgumentException("JSON pointer target does not exist");
        }
        return current;
    }

    private static Parent parent(JsonNode root, List<String> tokens) {
        if (tokens.isEmpty()) throw new IllegalArgumentException("Empty JSON pointer is not supported");
        JsonNode current = root;
        for (String token : tokens.subList(0, tokens.size() - 1)) {
            if (current.isArray()) {
                current = current.get(index(token, current.size() - 1));
            } else if (current.isObject()) {
                current = current.get(token);
            } else {
                current = null;
            }
            if (current == null) throw new IllegalArgumentException("JSON pointer parent does not exist");
        }
        if (!current.isContainerNode()) throw new IllegalArgumentException("JSON pointer parent is not a container");
        return new Parent(current);
    }

    private record Parent(JsonNode node) {}

    private static String last(List<String> tokens) {
        return tokens.get(tokens.size() - 1);
    }

    private static int index(String token, int max) {
        int value;
        try {
            value = Integer.parseInt(token);
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("Invalid array index: " + token);
        }
        if (value < 0 || value > max) throw new IllegalArgumentException("Array index out of range: " + token);
        return value;
    }

    private static List<String> tokens(String pointer) {
        if (pointer == null || !pointer.startsWith("/")) {
            throw new IllegalArgumentException("JSON Pointer must start with /");
        }
        String[] raw = pointer.substring(1).split("/", -1);
        List<String> result = new ArrayList<>(raw.length);
        for (String token : raw) {
            result.add(token.replace("~1", "/").replace("~0", "~"));
        }
        return result;
    }
}
