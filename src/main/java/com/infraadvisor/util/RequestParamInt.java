package com.infraadvisor.util;

public final class RequestParamInt {

    private RequestParamInt() {}

    /**
     * Параметр из query как число: пустая строка (часто при «сбросе» в UI) → {@code null}, без 400
     * от Spring при bind в {@code Integer}.
     */
    public static Integer optionalInt(String... candidates) {
        for (String raw : candidates) {
            if (raw == null) {
                continue;
            }
            String s = raw.trim();
            if (s.isEmpty()) {
                return null;
            }
            try {
                return Integer.valueOf(s);
            } catch (NumberFormatException ignored) {
                return null;
            }
        }
        return null;
    }

    public static String firstNonBlank(String a, String b) {
        if (a != null && !a.isBlank()) {
            return a.trim();
        }
        if (b != null && !b.isBlank()) {
            return b.trim();
        }
        return null;
    }
}
