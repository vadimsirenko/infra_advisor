package com.infraadvisor.service.infracsv;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class InfraCsvImportPayloadBuilderTest {

    private final ObjectMapper mapper = new ObjectMapper();

    @Test
    @DisplayName("OKD и VM: тэги попадают в okd_tags и tags внутри vms")
    void buildsOkdAndVmTagsInPayload() throws Exception {
        List<InfraCsvParsedRow> rows =
                List.of(
                        new InfraCsvParsedRow(
                                2, "P1", "N", "dev", "OKD", "ns1", "", List.of("okd", "extra_okd")),
                        new InfraCsvParsedRow(
                                3, "P1", "N", "dev", "VM", "host1", "", List.of("linux", "windows")));

        JsonNode root = InfraCsvImportPayloadBuilder.build(mapper, rows);
        JsonNode pec = root.get("pecs").get(0);
        assertThat(pec.get("okd_tags").toString()).contains("okd").contains("extra_okd");
        JsonNode vm = pec.get("vms").get(0);
        assertThat(vm.get("tags").toString()).contains("linux").contains("windows");
    }
}
