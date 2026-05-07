package com.infraadvisor.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/**
 * Тэг (ярлык) для инфраструктуры, метрик и правил.
 *
 * <p>Тэги нужны, чтобы выбирать «какие метрики/правила подходят конкретному объекту инфры».
 * Пример: у VM тэг {@code linux} — значит к ней подходят метрики/правила с тэгом {@code linux}.
 */
@Entity
@Table(name = "tag")
public class TagEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Integer id;

    @Column(nullable = false, length = 128, unique = true)
    private String code;

    public Integer getId() {
        return id;
    }

    public void setId(Integer id) {
        this.id = id;
    }

    public String getCode() {
        return code;
    }

    public void setCode(String code) {
        this.code = code;
    }
}

