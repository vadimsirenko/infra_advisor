package com.infraadvisor.exception;

/** Нарушение бизнес-ограничений (дубликат связи и т.п.) — HTTP 409. */
public class ConflictException extends RuntimeException {

    public ConflictException(String message) {
        super(message);
    }
}
