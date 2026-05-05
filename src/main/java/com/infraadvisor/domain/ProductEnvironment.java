package com.infraadvisor.domain;

import com.fasterxml.jackson.annotation.JsonAlias;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.persistence.CascadeType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.OneToMany;
import jakarta.persistence.OneToOne;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;

@Entity
@Table(
        name = "product_environment",
        uniqueConstraints =
                @UniqueConstraint(
                        name = "uq_product_environment",
                        columnNames = {"product_id", "environment_id"}))
@JsonIgnoreProperties(ignoreUnknown = true)
public class ProductEnvironment {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Integer id;

    @Column(name = "product_id", nullable = false)
    @JsonAlias({"product_id", "application_id"})
    private Integer applicationId;

    @Column(name = "environment_id", nullable = false)
    @JsonAlias({"environment_id", "contour_type_id"})
    private Integer contourTypeId;

    @OneToOne(
            mappedBy = "productEnvironment",
            cascade = CascadeType.ALL,
            orphanRemoval = true,
            fetch = FetchType.EAGER)
    @JsonIgnore
    private OkdEntity okdEntity;

    @OneToMany(
            mappedBy = "productEnvironment",
            cascade = CascadeType.ALL,
            orphanRemoval = true,
            fetch = FetchType.EAGER)
    @JsonIgnore
    private List<VirtualMachineEntity> virtualMachineEntities = new ArrayList<>();

    @Column(name = "keycloak_realm")
    private String keycloakRealm;

    public Integer getId() {
        return id;
    }

    public void setId(Integer id) {
        this.id = id;
    }

    @JsonProperty("product_id")
    @JsonAlias({"application_id"})
    public Integer getApplicationId() {
        return applicationId;
    }

    public void setApplicationId(Integer applicationId) {
        this.applicationId = applicationId;
    }

    @JsonProperty("environment_id")
    @JsonAlias({"contour_type_id"})
    public Integer getContourTypeId() {
        return contourTypeId;
    }

    public void setContourTypeId(Integer contourTypeId) {
        this.contourTypeId = contourTypeId;
    }

    public String getKeycloakRealm() {
        return keycloakRealm;
    }

    public void setKeycloakRealm(String keycloakRealm) {
        this.keycloakRealm = keycloakRealm;
    }

    @JsonIgnore
    public OkdEntity getOkdEntity() {
        return okdEntity;
    }

    @JsonIgnore
    public void setOkdEntity(OkdEntity okdEntity) {
        this.okdEntity = okdEntity;
    }

    @JsonProperty("okd")
    public Okd getOkd() {
        if (okdEntity == null) {
            return null;
        }
        List<Pod> podRecords =
                okdEntity.getPods().stream()
                        .map(
                                p ->
                                        new Pod(p.getService().getId()))
                        .collect(Collectors.toList());
        return new Okd(okdEntity.getNamespace(), podRecords);
    }

    @JsonProperty("okd")
    public void setOkd(Okd okd) {
        if (okd == null) {
            removeOkdEntityAssociation();
            return;
        }
        if (okd.namespace() == null || okd.namespace().isBlank()) {
            removeOkdEntityAssociation();
            return;
        }
        if (this.okdEntity == null) {
            this.okdEntity = new OkdEntity();
            this.okdEntity.setProductEnvironment(this);
        } else {
            this.okdEntity.getPods().clear();
        }
        this.okdEntity.setNamespace(okd.namespace().trim());
    }

    @JsonProperty("virtual_machine")
    public List<VirtualMachine> getVirtualMachine() {
        return virtualMachineEntities.stream()
                .map(vm -> new VirtualMachine(vm.getHostName(), vm.getIp()))
                .collect(Collectors.toList());
    }

    @JsonProperty("virtual_machine")
    public void setVirtualMachine(List<VirtualMachine> vms) {
        virtualMachineEntities.clear();
        if (vms == null) {
            return;
        }
        for (VirtualMachine vm : vms) {
            if (vm == null) {
                continue;
            }
            if ((vm.hostName() == null || vm.hostName().isBlank())
                    && (vm.ip() == null || vm.ip().isBlank())) {
                continue;
            }
            VirtualMachineEntity e = new VirtualMachineEntity();
            e.setProductEnvironment(this);
            e.setHostName(
                    vm.hostName() == null || vm.hostName().isBlank() ? null : vm.hostName().trim());
            e.setIp(vm.ip() == null || vm.ip().isBlank() ? null : vm.ip().trim());
            virtualMachineEntities.add(e);
        }
    }

    /** UI / legacy: плоское поле namespace OKD. */
    @JsonProperty("okd_namespace")
    public String getOkdNamespaceAlias() {
        return okdEntity == null || okdEntity.getNamespace() == null
                ? null
                : okdEntity.getNamespace();
    }

    @JsonProperty("okd_namespace")
    public void setOkdNamespaceAlias(String s) {
        if (s == null || s.isBlank()) {
            removeOkdEntityAssociation();
            return;
        }
        setOkd(new Okd(s.trim()));
    }

    /** Удаляет привязки pod и ссылку на OKD у PEC; саму строку {@code okd} при необходимости удаляет вызывающий код через репозиторий (иначе Hibernate и NOT NULL FK на {@code okd}). */
    private void removeOkdEntityAssociation() {
        if (this.okdEntity == null) {
            return;
        }
        this.okdEntity.getPods().clear();
        this.okdEntity = null;
    }

    /** UI / legacy: сериализованный список ВМ, как в колонке `vm_namespace`. */
    @JsonProperty("vm_namespace")
    public String getVmNamespaceAlias() {
        return rawFromVms(getVirtualMachine());
    }

    @JsonProperty("vm_namespace")
    public void setVmNamespaceAlias(String raw) {
        if (raw == null || raw.isBlank()) {
            setVirtualMachine(List.of());
            return;
        }
        setVirtualMachine(vmsFromRaw(raw));
    }

    private static List<VirtualMachine> vmsFromRaw(String raw) {
        if (raw == null || raw.isBlank()) {
            return List.of();
        }
        List<VirtualMachine> out = new ArrayList<>();
        for (String token : raw.split(",")) {
            String t = token.trim();
            if (t.isEmpty()) {
                continue;
            }
            out.add(vmFromToken(t));
        }
        return out;
    }

    private static VirtualMachine vmFromToken(String token) {
        String[] parts = token.split("\\|", 2);
        if (parts.length == 2) {
            String host = parts[0].trim();
            String ip = parts[1].trim();
            return new VirtualMachine(host.isBlank() ? null : host, ip.isBlank() ? null : ip);
        }
        String ip = token.trim();
        return new VirtualMachine(null, ip.isBlank() ? null : ip);
    }

    private static String rawFromVms(List<VirtualMachine> items) {
        if (items == null || items.isEmpty()) {
            return null;
        }
        String s =
                items.stream()
                        .map(
                                vm -> {
                                    if (vm == null) {
                                        return "";
                                    }
                                    String host = vm.hostName() == null ? "" : vm.hostName().trim();
                                    String ip = vm.ip() == null ? "" : vm.ip().trim();
                                    if (host.isBlank() && ip.isBlank()) {
                                        return "";
                                    }
                                    if (host.isBlank()) {
                                        return ip;
                                    }
                                    if (ip.isBlank()) {
                                        return host;
                                    }
                                    return host + "|" + ip;
                                })
                        .filter(x -> !x.isBlank())
                        .distinct()
                        .collect(Collectors.joining(","));
        return s.isBlank() ? null : s;
    }
}
