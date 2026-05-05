package com.infraadvisor.util;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

public class JsonMergeTest {

    private final ObjectMapper mapper = new ObjectMapper();

    @Test
    @DisplayName("deepMerge: overlay overwrites fields and preserves unrelated base fields")
    void deepMergeOverwritesAndPreservesFields() throws Exception {
        JsonNode base =
                mapper.readTree(
                        """
                        {
                          "query": "q1",
                          "response_parse": { "series": { "mode": "label_match", "label_match": {"a":"{a}","b":"{b}"} }, "x": 1 },
                          "keep": 123
                        }
                        """);
        JsonNode overlay =
                mapper.readTree(
                        """
                        {
                          "query": "q2",
                          "response_parse": { "series": { "label_match": {"b":"override"} } }
                        }
                        """);

        JsonNode merged = JsonMerge.deepMerge(base, overlay);
        assertThat(merged.path("keep").asInt()).isEqualTo(123);
        assertThat(merged.path("query").asText()).isEqualTo("q2");
        assertThat(merged.path("response_parse").path("x").asInt()).isEqualTo(1);
        assertThat(merged.path("response_parse").path("series").path("mode").asText()).isEqualTo("label_match");
        assertThat(merged.path("response_parse").path("series").path("label_match").path("a").asText()).isEqualTo("{a}");
        assertThat(merged.path("response_parse").path("series").path("label_match").path("b").asText())
                .isEqualTo("override");
    }

    @Test
    @DisplayName("replaceInJsonStrings: replaces placeholders recursively in objects and arrays")
    void replaceInJsonStringsRecursively() throws Exception {
        JsonNode tpl =
                mapper.readTree(
                        """
                        {
                          "query": "sum(rate(x{namespace=\\"{namespace}\\",container=\\"{container}\\"}[5m]))",
                          "arr": ["{namespace}", {"k":"{container}"}]
                        }
                        """);
        JsonNode out =
                JsonMerge.replaceInJsonStrings(tpl, java.util.Map.of("namespace", "ns-dev", "container", "bff"));
        assertThat(out.path("query").asText()).contains("namespace=\"ns-dev\"").contains("container=\"bff\"");
        assertThat(out.path("arr").get(0).asText()).isEqualTo("ns-dev");
        assertThat(out.path("arr").get(1).path("k").asText()).isEqualTo("bff");
    }
}

