package com.infraadvisor.util;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class DbJsonbTest {

    private final ObjectMapper objectMapper = new ObjectMapper();

    /** Имитация PGobject: у драйвера есть метод getValue() -> JSON-строка. */
    static final class FakePgObject {
        private final String value;

        FakePgObject(String value) {
            this.value = value;
        }

        @SuppressWarnings("unused")
        public String getValue() {
            return value;
        }
    }

    @Test
    void toJsonNode_parsesStringJson() {
        JsonNode n = DbJsonb.toJsonNode(objectMapper, "{\"a\":1,\"b\":[true]}");
        assertThat(n).isNotNull();
        assertThat(n.get("a").asInt()).isEqualTo(1);
        assertThat(n.get("b").isArray()).isTrue();
    }

    @Test
    void toJsonNode_readsViaGetValueLikePgobject() {
        JsonNode n = DbJsonb.toJsonNode(objectMapper, new FakePgObject("{\"k\":\"v\"}"));
        assertThat(n).isNotNull();
        assertThat(n.get("k").asText()).isEqualTo("v");
    }

    @Test
    void toJava_returnsMapOrList() {
        Object mapObj = DbJsonb.toJava(objectMapper, "{\"x\":1}");
        assertThat(mapObj).isInstanceOf(Map.class);
        assertThat(((Map<?, ?>) mapObj).get("x")).isEqualTo(1);

        Object listObj = DbJsonb.toJava(objectMapper, "[1,2,3]");
        assertThat(listObj).isInstanceOf(List.class);
        @SuppressWarnings("unchecked")
        List<Object> list = (List<Object>) listObj;
        assertThat(list).containsExactly(1, 2, 3);
    }

    @Test
    void toMap_and_toList_areStrict() {
        Map<String, Object> m = DbJsonb.toMap(objectMapper, "{\"a\":true}");
        assertThat(m).containsEntry("a", true);

        List<Object> l = DbJsonb.toList(objectMapper, "[{\"a\":1}]");
        assertThat(l).hasSize(1);
        assertThat(l.get(0)).isInstanceOf(Map.class);
    }
}

