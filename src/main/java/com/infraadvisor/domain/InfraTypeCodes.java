package com.infraadvisor.domain;

/**
 * Коды {@code infra_type} в API и БД: одна точка входа, чтобы не плодить опечатки в строках.
 *
 * <p>Справочник в БД остаётся источником расширяемых значений; здесь — только то, что жёстко зашито в Java-логике.
 */
public final class InfraTypeCodes {

    private InfraTypeCodes() {}

    public static final String DOCKER = "docker";
    public static final String VM = "vm";
    public static final String OKD = "okd";
    /** Контейнер внутри OKD (сервис с привязкой okd_pod). */
    public static final String OKD_CONTAINER = "okd_container";
    public static final String KEYCLOAK = "keycloak";
}
