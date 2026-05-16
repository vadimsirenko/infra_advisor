package com.infraadvisor.service.infracsv;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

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
                pec.okdTags.addAll(row.tagCodes());
            } else if ("vm".equals(t)) {
                String host = row.name().trim();
                String ip = row.ip() == null ? "" : row.ip().trim();
                pec.addVm(host, ip.isBlank() ? null : ip, row.tagCodes());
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
                ArrayNode okdTags = mapper.createArrayNode();
                for (String code : pa.okdTags) {
                    okdTags.add(code);
                }
                e.set("okd_tags", okdTags);
            }
            ArrayNode vms = mapper.createArrayNode();
            for (VmAgg vmAgg : pa.vms.values()) {
                ObjectNode vm = mapper.createObjectNode();
                vm.put("host_name", vmAgg.hostName);
                if (vmAgg.ip == null) {
                    vm.putNull("ip");
                } else {
                    vm.put("ip", vmAgg.ip);
                }
                ArrayNode vmTags = mapper.createArrayNode();
                for (String code : vmAgg.tags) {
                    vmTags.add(code);
                }
                vm.set("tags", vmTags);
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
        final Set<String> okdTags = new LinkedHashSet<>();
        /** Ключ — lower(host). */
        final Map<String, VmAgg> vms = new LinkedHashMap<>();

        PecAgg(String productCode, String environmentCode) {
            this.productCode = productCode;
            this.environmentCode = environmentCode;
        }

        void addVm(String host, String ip, Iterable<String> tagCodes) {
            String h = host.trim();
            VmAgg vm = vms.computeIfAbsent(h.toLowerCase(Locale.ROOT), k -> new VmAgg(h, ip));
            if (tagCodes != null) {
                for (String code : tagCodes) {
                    vm.tags.add(code);
                }
            }
        }
    }

    private static final class VmAgg {
        final String hostName;
        final String ip;
        final Set<String> tags = new LinkedHashSet<>();

        VmAgg(String hostName, String ip) {
            this.hostName = hostName;
            this.ip = ip;
        }
    }
}
