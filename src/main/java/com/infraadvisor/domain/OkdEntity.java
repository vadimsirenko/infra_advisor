package com.infraadvisor.domain;

import com.fasterxml.jackson.annotation.JsonIgnore;
import jakarta.persistence.CascadeType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.OneToMany;
import jakarta.persistence.OneToOne;
import jakarta.persistence.Table;
import java.util.ArrayList;
import java.util.List;

@Entity
@Table(name = "okd")
public class OkdEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Integer id;

    @OneToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "product_environment_id", nullable = false, unique = true)
    @JsonIgnore
    private ProductEnvironment productEnvironment;

    @Column(nullable = false, length = 512)
    private String namespace;

    @OneToMany(
            mappedBy = "okd",
            cascade = CascadeType.ALL,
            orphanRemoval = true,
            fetch = FetchType.EAGER)
    private List<OkdPodEntity> pods = new ArrayList<>();

    public Integer getId() {
        return id;
    }

    public void setId(Integer id) {
        this.id = id;
    }

    @JsonIgnore
    public ProductEnvironment getProductEnvironment() {
        return productEnvironment;
    }

    @JsonIgnore
    public void setProductEnvironment(ProductEnvironment productEnvironment) {
        this.productEnvironment = productEnvironment;
    }

    public String getNamespace() {
        return namespace;
    }

    public void setNamespace(String namespace) {
        this.namespace = namespace;
    }

    public List<OkdPodEntity> getPods() {
        return pods;
    }

    public void setPods(List<OkdPodEntity> pods) {
        this.pods = pods;
    }
}
