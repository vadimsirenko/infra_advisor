package com.infraadvisor.service.infracsv;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

/**
 * После валидации CSV собирает JSON для {@code infra_apply_csv_import(jsonb)}: иерархия продукт → контуры (PEC) →
 * OKD / список ВМ. Один объект на пару (product_code, environment_code), без дубликатов контуров.
 */
public final class InfraCsvImportPayloadBuilder {

    private InfraCsvImportPayloadBuilder() {}

    public static ObjectNode build(ObjectMapper mapper, Iterable<InfraCsvParsedRow> uniqueRows) {
        LinkedHashMap<String, ProductAgg> products = new LinkedHashMap<>();
        LinkedHashMap<String, PecAgg> pecs = new LinkedHashMap<>();

        for (InfraCsvParsedRow row : uniqueRows) {
            String pl = productLower(row);
            products.putIfAbsent(
                    pl, new ProductAgg(row.productCode().trim(), row.productName().trim()));

            String pk = pecKey(row);
            PecAgg pec = pecs.computeIfAbsent(pk, k -> new PecAgg(row.productCode().trim(), row.kontur().trim()));

            String t = row.type().trim().toLowerCase(Locale.ROOT);
            if ("okd".equals(t)) {
                String ns = row.name().trim();
                if (pec.okdNamespace != null && !pec.okdNamespace.equalsIgnoreCase(ns)) {
                    throw new IllegalArgumentException(
                            "В файле для продукта «"
                                    + pec.productCode
                                    + "» контура «"
                                    + pec.environmentCode
                                    + "» указаны два разных namespace OKD: «"
                                    + pec.okdNamespace
                                    + "» и «"
                                    + ns
                                    + "».");
                }
                pec.okdNamespace = ns;
            } else if ("vm".equals(t)) {
                pec.addVmHost(row.name().trim());
            }
        }

        ObjectNode root = mapper.createObjectNode();
        root.put("version", 1);

        ArrayNode productsArr = mapper.createArrayNode();
        for (ProductAgg p : products.values()) {
            ObjectNode o = mapper.createObjectNode();
            o.put("code", p.code);
            o.put("name", p.name);
            productsArr.add(o);
        }
        root.set("products", productsArr);

        ArrayNode pecsArr = mapper.createArrayNode();
        for (PecAgg pa : pecs.values()) {
            ObjectNode e = mapper.createObjectNode();
            e.put("product_code", pa.productCode);
            e.put("environment_code", pa.environmentCode);
            if (pa.okdNamespace != null && !pa.okdNamespace.isBlank()) {
                e.put("okd_namespace", pa.okdNamespace);
            }
            ArrayNode vms = mapper.createArrayNode();
            for (String host : pa.vmHosts.values()) {
                ObjectNode vm = mapper.createObjectNode();
                vm.put("host_name", host);
                vms.add(vm);
            }
            e.set("vms", vms);
            pecsArr.add(e);
        }
        root.set("pecs", pecsArr);

        return root;
    }

    private static String productLower(InfraCsvParsedRow r) {
        return r.productCode().trim().toLowerCase(Locale.ROOT);
    }

    private static String pecKey(InfraCsvParsedRow r) {
        return productLower(r) + "|" + r.kontur().trim().toLowerCase(Locale.ROOT);
    }

    private static final class ProductAgg {
        final String code;
        final String name;

        ProductAgg(String code, String name) {
            this.code = code;
            this.name = name;
        }
    }

    private static final class PecAgg {
        final String productCode;
        final String environmentCode;
        String okdNamespace;
        /** Ключ — lower(host), значение — как в первой строке файла (для стабильного отображения). */
        final Map<String, String> vmHosts = new LinkedHashMap<>();

        PecAgg(String productCode, String environmentCode) {
            this.productCode = productCode;
            this.environmentCode = environmentCode;
        }

        void addVmHost(String host) {
            String h = host.trim();
            vmHosts.putIfAbsent(h.toLowerCase(Locale.ROOT), h);
        }
    }
}
