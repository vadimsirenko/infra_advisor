package com.infraadvisor.dto;

import com.fasterxml.jackson.annotation.JsonAlias;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.infraadvisor.domain.Application;
import com.infraadvisor.domain.ContourType;
import com.infraadvisor.domain.Okd;
import com.infraadvisor.domain.Pod;
import com.infraadvisor.domain.ProductEnvironment;
import com.infraadvisor.domain.VirtualMachine;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.stream.Collectors;

/**
 * DTO для {@code DomainWebController}: продукты, контуры (environment), связки PEC.
 *
 * <p>В проекте Jackson с именами в {@code SNAKE_CASE}, поэтому {@code productId} в JSON станет
 * {@code product_id} — как раньше у JPA-сущностей с аннотациями.
 */
public final class DomainDtos {

    private DomainDtos() {}

    // --- Продукт (таблица product, сущность Application) ---

    public record ProductRow(int id, String code, String name, String description) {}

    /** Создание продукта: код и имя обязательны в БД. */
    public record ProductCreateRequest(String code, String name, String description) {}

    /** Частичное обновление: {@code null} — поле не меняем (кроме {@code description} — как в старом API). */
    public record ProductPatchRequest(String code, String name, String description) {}

    public static ProductRow fromApplication(Application a) {
        return new ProductRow(
                a.getId(),
                a.getCode(),
                a.getName(),
                a.getDescription());
    }

    // --- Контур / среда (таблица environment, сущность ContourType) ---

    public record EnvironmentRow(int id, String code, String name) {}

    public record EnvironmentCreateRequest(String code, String name) {}

    /** Обновление контура (PUT): поля {@code null} не меняем. */
    public record EnvironmentUpdateRequest(String code, String name) {}

    public static EnvironmentRow fromEnvironment(ContourType e) {
        return new EnvironmentRow(e.getId(), e.getCode(), e.getName());
    }

    // --- PEC (product_environment) ---

    /** Виртуальная машина в составе PEC (как в JSON у сущности). */
    public record PecVmRow(String hostName, String ip) {}

    /** Pod в составе OKD у PEC: только id сервиса. */
    public record PecPodRow(int serviceId) {}

    /** OKD: namespace и привязанные pod-ы. */
    public record PecOkdRow(String namespace, List<PecPodRow> pods) {}

    /**
     * Полный ответ по PEC для UI: те же поля, что раньше отдавала сущность {@link ProductEnvironment},
     * но без JPA/Hibernate-полей.
     */
    public record ProductEnvironmentRow(
            int id,
            int productId,
            int environmentId,
            String keycloakRealm,
            PecOkdRow okd,
            List<PecVmRow> virtualMachine,
            String okdNamespace,
            String vmNamespace) {}

    /**
     * Тело {@code POST .../product-env-config/{cid}/metrics/{mid}/template}: {@code enabled} по умолчанию {@code
     * false}, если поле не передали (как {@code path("enabled").asBoolean(false)}).
     */
    public record PecMetricTemplateBody(Boolean enabled, JsonNode requestData) {}

    /**
     * Создание PEC (POST): идентификаторы продукта и контура обязательны; вложенные {@code okd} / {@code
     * virtual_machine} — как в прежнем JSON.
     */
    public record ProductEnvironmentCreateBody(
            @JsonAlias({"application_id", "product_id"}) Integer productId,
            @JsonAlias({"contour_type_id", "environment_id"}) Integer environmentId,
            String keycloakRealm,
            JsonNode okd,
            JsonNode virtualMachine,
            String okdNamespace,
            String vmNamespace) {}

    /**
     * Обновление PEC (PUT): каждое поле — {@link JsonNode}; {@code null} у компонента записи значит «ключа в JSON не
     * было», блок не трогаем (как {@code body.has(...)}).
     */
    public record ProductEnvironmentPatchBody(
            JsonNode okdNamespace,
            JsonNode vmNamespace,
            JsonNode okd,
            JsonNode virtualMachine,
            JsonNode keycloakRealm) {}

    /**
     * Результат подготовки INSERT: сущность для {@code save} и тот же разбор {@code okd} для синхронизации pod-ов.
     */
    public record PecInsertPrepare(ProductEnvironment entity, Okd okdForSync) {}

    public static PecInsertPrepare preparePecInsert(ProductEnvironmentCreateBody body, ObjectMapper om) {
        if (body.productId() == null || body.environmentId() == null) {
            throw new IllegalArgumentException("Укажите product_id и environment_id");
        }
        ProductEnvironment c = new ProductEnvironment();
        c.setId(null);
        c.setApplicationId(body.productId());
        c.setContourTypeId(body.environmentId());
        // Тот же порядок, что в applyProductEnvironmentPatch: сначала legacy-строки, потом полный okd, потом ВМ и realm.
        if (body.okdNamespace() != null && !body.okdNamespace().isBlank()) {
            c.setOkdNamespaceAlias(body.okdNamespace());
        }
        if (body.vmNamespace() != null && !body.vmNamespace().isBlank()) {
            c.setVmNamespaceAlias(body.vmNamespace());
        }
        Okd decodedForSync = okdFromJsonOrNull(body.okd(), om);
        if (decodedForSync != null) {
            c.setOkd(decodedForSync);
        }
        if (body.virtualMachine() != null && !body.virtualMachine().isNull()) {
            c.setVirtualMachine(parseVirtualMachines(body.virtualMachine()));
        }
        if (body.keycloakRealm() != null) {
            c.setKeycloakRealm(body.keycloakRealm());
        }
        return new PecInsertPrepare(c, decodedForSync);
    }

    /**
     * Частичное обновление PEC: полный {@code okd} (с pods) через {@link ObjectMapper}, как при POST. Возвращает тот
     * же разбор {@code okd}, что уходит в {@link com.infraadvisor.service.PecRelationService#syncOkdPods} — один раз,
     * без повторного {@code convertValue} в контроллере.
     */
    public static Okd applyProductEnvironmentPatch(
            ProductEnvironment ex, ProductEnvironmentPatchBody p, ObjectMapper om) {
        if (p.okdNamespace() != null) {
            ex.setOkd(new Okd(textOrNull(p.okdNamespace())));
        }
        if (p.vmNamespace() != null) {
            String token = textOrNull(p.vmNamespace());
            ex.setVirtualMachine(token == null ? List.of() : List.of(new VirtualMachine(null, token)));
        }
        Okd okdForSync = null;
        if (p.okd() != null) {
            okdForSync = okdFromJsonOrNull(p.okd(), om);
            ex.setOkd(okdForSync);
        }
        if (p.virtualMachine() != null) {
            ex.setVirtualMachine(parseVirtualMachines(p.virtualMachine()));
        }
        if (p.keycloakRealm() != null) {
            ex.setKeycloakRealm(textOrNull(p.keycloakRealm()));
        }
        return okdForSync;
    }

    /**
     * Полный {@link Okd} из JSON (как при POST): строка с namespace, объект с {@code namespace} и {@code pods} и
     * т.д.; {@code null} в JSON или отсутствие узла — {@code null}.
     */
    public static Okd okdFromJsonOrNull(JsonNode node, ObjectMapper om) {
        if (node == null || node.isNull()) {
            return null;
        }
        return om.convertValue(node, Okd.class);
    }

    private static String textOrNull(JsonNode n) {
        return n == null || n.isNull() ? null : n.asText();
    }

    public static List<VirtualMachine> parseVirtualMachines(JsonNode n) {
        if (n == null || n.isNull()) {
            return List.of();
        }
        if (n.isObject()) {
            return List.of(parseVm(n));
        }
        if (!n.isArray()) {
            return List.of();
        }
        List<VirtualMachine> out = new ArrayList<>();
        for (JsonNode x : n) {
            VirtualMachine vm = parseVm(x);
            if (vm != null) {
                out.add(vm);
            }
        }
        return out;
    }

    private static VirtualMachine parseVm(JsonNode n) {
        if (n == null || n.isNull()) {
            return null;
        }
        if (n.isTextual()) {
            String ip = n.asText();
            return ip == null || ip.isBlank() ? null : new VirtualMachine(null, ip);
        }
        if (!n.isObject()) {
            return null;
        }
        String hostName = textOrNull(n.get("host_name"));
        String ip = textOrNull(n.get("ip"));
        if ((hostName == null || hostName.isBlank()) && (ip == null || ip.isBlank())) {
            return null;
        }
        return new VirtualMachine(hostName, ip);
    }

    public static ProductEnvironmentRow fromPec(ProductEnvironment pec) {
        Okd o = pec.getOkd();
        PecOkdRow okdRow = null;
        if (o != null && o.namespace() != null && !o.namespace().isBlank()) {
            List<PecPodRow> pods =
                    o.pods() == null
                            ? List.of()
                            : o.pods().stream()
                                    .filter(Objects::nonNull)
                                    .map(Pod::serviceId)
                                    .filter(Objects::nonNull)
                                    .map(svcId -> new PecPodRow(svcId))
                                    .collect(Collectors.toList());
            okdRow = new PecOkdRow(o.namespace(), pods);
        }
        List<PecVmRow> vms =
                pec.getVirtualMachine().stream()
                        .filter(Objects::nonNull)
                        .map(vm -> new PecVmRow(vm.hostName(), vm.ip()))
                        .collect(Collectors.toList());
        return new ProductEnvironmentRow(
                pec.getId(),
                pec.getApplicationId(),
                pec.getContourTypeId(),
                pec.getKeycloakRealm(),
                okdRow,
                vms,
                pec.getOkdNamespaceAlias(),
                pec.getVmNamespaceAlias());
    }
}
