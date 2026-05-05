package com.infraadvisor.domain;

/** Привязка сервиса к OKD; лимиты CPU/RAM берутся из метрик, не хранятся здесь. */
public record Pod(Integer serviceId) {}

