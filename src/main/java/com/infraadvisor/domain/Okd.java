package com.infraadvisor.domain;

import java.util.List;

public record Okd(String namespace, List<Pod> pods) {
    public Okd(String namespace) {
        this(namespace, List.of());
    }
}

