package com.infraadvisor.util;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.lang.reflect.Method;
import java.util.List;
import java.util.Map;

/**
 * Утилита для чтения PostgreSQL JSONB из JDBC ResultSet.
 *
 * <p>Почему это нужно:
 * драйвер PostgreSQL часто отдаёт {@code jsonb} как {@code PGobject} (runtime-класс драйвера),
 * и прямой каст {@code (JsonNode) rs.getObject(...)} падает с {@code ClassCastException}.
 *
 * <p>Правило: превращаем значение в строку JSON и парсим через {@link ObjectMapper}.
 */
public final class DbJsonb {

    private DbJsonb() {}

    /**
     * Возвращает JSON как {@link JsonNode}.
     *
     * <p>Используйте, если дальше вы хотите ходить по JSON (path/has/get) или отдать JSON как есть.
     */
    public static JsonNode toJsonNode(ObjectMapper objectMapper, Object dbValue) {
        if (dbValue == null) return null;
        if (dbValue instanceof JsonNode n) return n;
        if (dbValue instanceof String s) return readJson(objectMapper, s);

        // Без зависимости compile-time на org.postgresql:postgresql (она в pom runtime).
        // Пробуем достать "value" рефлексией (PGobject#getValue()).
        try {
            Method m = dbValue.getClass().getMethod("getValue");
            Object v = m.invoke(dbValue);
            if (v instanceof String s) return readJson(objectMapper, s);
        } catch (Exception ignored) {
            // fallback ниже
        }

        return readJson(objectMapper, dbValue.toString());
    }

    /**
     * Возвращает JSON как обычные Java-структуры:
     *
     * <ul>
     *   <li>JSON object → {@code Map<String, Object>}</li>
     *   <li>JSON array → {@code List<Object>}</li>
     *   <li>строки/числа/boolean/null → соответствующие типы</li>
     * </ul>
     *
     * <p>Это удобно, когда вы хотите положить результат в DTO/Map без привязки к Jackson API.
     */
    public static Object toJava(ObjectMapper objectMapper, Object dbValue) {
        JsonNode n = toJsonNode(objectMapper, dbValue);
        if (n == null || n.isNull()) return null;
        return objectMapper.convertValue(n, Object.class);
    }

    /**
     * То же самое, что {@link #toJava(ObjectMapper, Object)}, но ожидаем JSON object.
     *
     * <p>Если в поле лежит JSON array/скаляр — будет IllegalStateException.
     */
    public static Map<String, Object> toMap(ObjectMapper objectMapper, Object dbValue) {
        Object v = toJava(objectMapper, dbValue);
        if (v == null) return null;
        if (v instanceof Map<?, ?> m) {
            @SuppressWarnings("unchecked")
            Map<String, Object> out = (Map<String, Object>) m;
            return out;
        }
        throw new IllegalStateException("Ожидали JSON object (Map), но пришло: " + v.getClass().getName());
    }

    /**
     * То же самое, что {@link #toJava(ObjectMapper, Object)}, но ожидаем JSON array.
     *
     * <p>Если в поле лежит JSON object/скаляр — будет IllegalStateException.
     */
    public static List<Object> toList(ObjectMapper objectMapper, Object dbValue) {
        Object v = toJava(objectMapper, dbValue);
        if (v == null) return null;
        if (v instanceof List<?> l) {
            @SuppressWarnings("unchecked")
            List<Object> out = (List<Object>) l;
            return out;
        }
        throw new IllegalStateException("Ожидали JSON array (List), но пришло: " + v.getClass().getName());
    }

    private static JsonNode readJson(ObjectMapper objectMapper, String json) {
        try {
            return objectMapper.readTree(json);
        } catch (Exception e) {
            throw new IllegalStateException("Не удалось прочитать JSON из поля JSONB: " + json, e);
        }
    }
}

