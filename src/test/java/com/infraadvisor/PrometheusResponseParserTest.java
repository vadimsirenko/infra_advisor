package com.infraadvisor;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.infraadvisor.service.prometheus.PrometheusResponseParser;
import com.infraadvisor.service.prometheus.PrometheusResponseParser.TsValue;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class PrometheusResponseParserTest {

    private final PrometheusResponseParser parser = new PrometheusResponseParser();
    private final ObjectMapper mapper = new ObjectMapper();

    @Test
    @DisplayName("PrometheusResponseParser: label_match + reduce=max выбирает максимум по timestamp")
    void matrixLabelMatchAndMaxReduce() throws Exception {
        String body =
                """
                {"status":"success","data":{"resultType":"matrix","result":[
                  {"metric":{"container":"bff","x":"1"},"values":[["100","1"],["200","3"]]},
                  {"metric":{"container":"bff","x":"2"},"values":[["100","2"],["200","1"]]},
                  {"metric":{"container":"other"},"values":[["100","99"]]}
                ]}}
                """;
        ObjectNode rp = mapper.createObjectNode();
        rp.putObject("series").put("mode", "label_match").putObject("label_match").put("container", "bff");
        rp.put("per_timestamp_reduce", "max");

        List<TsValue> pts = parser.parse(body, rp);
        assertThat(pts).as("Step: парсер возвращает точки только для matching series").hasSize(2);
        assertThat(pts.get(0).value()).as("Step: t=100 max(1,2)=2").isEqualTo(2.0);
        assertThat(pts.get(1).value()).as("Step: t=200 max(3,1)=3").isEqualTo(3.0);
    }

    @Test
    @DisplayName("PrometheusResponseParser: возвращает пусто если ни одна серия не совпала с label_match")
    void emptyWhenNoMatch() throws Exception {
        String body =
                """
                {"status":"success","data":{"resultType":"matrix","result":[
                  {"metric":{"container":"x"},"values":[["1","1"]]}
                ]}}
                """;
        ObjectNode rp = mapper.createObjectNode();
        rp.putObject("series").put("mode", "label_match").putObject("label_match").put("container", "bff");
        List<TsValue> pts = parser.parse(body, rp);
        assertThat(pts).as("Step: при отсутствии совпадений возвращаем пустой список").isEmpty();
    }
}
