package com.infraadvisor.util;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.fasterxml.jackson.databind.node.TextNode;

/** Глубокое слияние JSON-объектов: поля из {@code overlay} перекрывают {@code base}. */
public final class JsonMerge {

    private JsonMerge() {}

    public static JsonNode deepMerge(JsonNode base, JsonNode overlay) {
        if (overlay == null || overlay.isNull() || !overlay.isObject()) {
            return base == null ? overlay : base;
        }
        if (base == null || base.isNull() || !base.isObject()) {
            return overlay.deepCopy();
        }
        ObjectNode out = ((ObjectNode) base).deepCopy();
        overlay.fields()
                .forEachRemaining(
                        e -> {
                            String k = e.getKey();
                            JsonNode v = e.getValue();
                            if (out.has(k) && out.get(k).isObject() && v.isObject()) {
                                out.set(k, deepMerge(out.get(k), v));
                            } else {
                                out.set(k, v.deepCopy());
                            }
                        });
        return out;
    }

    public static String replacePlaceholders(String template, java.util.Map<String, String> vars) {
        if (template == null) {
            return "";
        }
        String s = template;
        for (var e : vars.entrySet()) {
            String v = e.getValue() == null ? "" : e.getValue();
            s = s.replace("{" + e.getKey() + "}", v);
        }
        return s;
    }

    /** Замена плейсхолдеров в строковых значениях JSON-дерева (рекурсивно). */
    public static JsonNode replaceInJsonStrings(JsonNode node, java.util.Map<String, String> vars) {
        if (node == null || node.isNull()) {
            return node;
        }
        if (node.isTextual()) {
            return TextNode.valueOf(replacePlaceholders(node.asText(), vars));
        }
        if (node.isObject()) {
            ObjectNode o = node.deepCopy();
            o.fields()
                    .forEachRemaining(
                            e -> o.set(e.getKey(), replaceInJsonStrings(e.getValue(), vars)));
            return o;
        }
        if (node.isArray()) {
            ArrayNode a = (ArrayNode) node.deepCopy();
            for (int i = 0; i < a.size(); i++) {
                a.set(i, replaceInJsonStrings(a.get(i), vars));
            }
            return a;
        }
        return node;
    }
}
