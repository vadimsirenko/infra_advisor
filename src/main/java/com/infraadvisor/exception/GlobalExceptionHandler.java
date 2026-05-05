package com.infraadvisor.exception;

import com.infraadvisor.dto.ApiDtos.ConstraintViolationItem;
import com.infraadvisor.dto.ApiDtos.ValidationFieldError;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.ConstraintViolation;
import jakarta.validation.ConstraintViolationException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.validation.BindException;
import org.springframework.validation.FieldError;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;

@RestControllerAdvice
public class GlobalExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(GlobalExceptionHandler.class);

    @ExceptionHandler(NotFoundException.class)
    public ResponseEntity<ProblemDetail> notFound(NotFoundException ex, HttpServletRequest req) {
        return ResponseEntity.status(HttpStatus.NOT_FOUND).body(problem(HttpStatus.NOT_FOUND, req, safeMsg(ex, "Не найдено")));
    }

    @ExceptionHandler(IllegalArgumentException.class)
    public ResponseEntity<ProblemDetail> badRequest(IllegalArgumentException ex, HttpServletRequest req) {
        return ResponseEntity.status(HttpStatus.BAD_REQUEST).body(problem(HttpStatus.BAD_REQUEST, req, safeMsg(ex, "Неверный запрос")));
    }

    @ExceptionHandler(ConflictException.class)
    public ResponseEntity<ProblemDetail> conflict(ConflictException ex, HttpServletRequest req) {
        return ResponseEntity.status(HttpStatus.CONFLICT).body(problem(HttpStatus.CONFLICT, req, safeMsg(ex, "Конфликт")));
    }

    @ExceptionHandler(DataIntegrityViolationException.class)
    public ResponseEntity<ProblemDetail> dataIntegrity(DataIntegrityViolationException ex, HttpServletRequest req) {
        String haystack = allCauseMessages(ex).toLowerCase(Locale.ROOT);
        if (isOkdPodServiceDuplicate(haystack)) {
            ProblemDetail pd =
                    problem(
                            HttpStatus.CONFLICT,
                            req,
                            "Этот сервис уже привязан к выбранному OKD (одна запись okd_pod на пару"
                                    + " «кластер OKD + сервис»). Выберите другой сервис или другой"
                                    + " namespace / контур.");
            enrichIntegrityDiagnostics(pd, ex, haystack);
            return ResponseEntity.status(HttpStatus.CONFLICT).body(pd);
        }
        ProblemDetail pd =
                problem(
                        HttpStatus.BAD_REQUEST,
                        req,
                        "Нарушение целостности данных в БД. Если это не ожидалось — см. журнал сервера.");
        enrichIntegrityDiagnostics(pd, ex, haystack);
        return ResponseEntity.status(HttpStatus.BAD_REQUEST).body(pd);
    }

    /** Стабильные поля для поддержки (без секретов); имя ограничения PostgreSQL, если удалось извлечь. */
    private static void enrichIntegrityDiagnostics(ProblemDetail pd, DataIntegrityViolationException ex, String haystackLower) {
        String constraint = extractPostgresConstraintName(ex);
        if (constraint != null && !constraint.isBlank()) {
            pd.setProperty("constraint", constraint);
        }
        String t = classifyIntegrityType(haystackLower);
        if (t != null) {
            pd.setProperty("integrityType", t);
        }
    }

    private static final Pattern PG_CONSTRAINT =
            Pattern.compile("constraint \\\"([^\\\"]+)\\\"", Pattern.CASE_INSENSITIVE);

    private static String extractPostgresConstraintName(DataIntegrityViolationException ex) {
        String raw = allCauseMessages(ex);
        Matcher m = PG_CONSTRAINT.matcher(raw);
        return m.find() ? m.group(1) : null;
    }

    private static String classifyIntegrityType(String haystackLower) {
        if (haystackLower.contains("foreign key")) {
            return "foreign_key";
        }
        if (haystackLower.contains("duplicate key") || haystackLower.contains("unique constraint")) {
            return "unique_violation";
        }
        if (haystackLower.contains("not null")) {
            return "not_null_violation";
        }
        return "unknown";
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    public ResponseEntity<ProblemDetail> badJson(HttpMessageNotReadableException ex, HttpServletRequest req) {
        // Частая причина: невалидный JSON в теле запроса.
        return ResponseEntity.status(HttpStatus.BAD_REQUEST)
                .body(problem(HttpStatus.BAD_REQUEST, req, "Не получилось прочитать JSON в теле запроса. Проверьте запятые, кавычки и типы полей."));
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<ProblemDetail> invalidBody(MethodArgumentNotValidException ex, HttpServletRequest req) {
        ProblemDetail pd = problem(HttpStatus.BAD_REQUEST, req, "Проверьте поля в теле запроса (JSON): есть ошибки валидации.");
        List<ValidationFieldError> errors = new ArrayList<>();
        for (FieldError fe : ex.getBindingResult().getFieldErrors()) {
            errors.add(new ValidationFieldError(fe.getField(), fe.getDefaultMessage(), fe.getRejectedValue()));
        }
        pd.setProperty("errors", errors);
        return ResponseEntity.status(HttpStatus.BAD_REQUEST).body(pd);
    }

    @ExceptionHandler(BindException.class)
    public ResponseEntity<ProblemDetail> invalidBinding(BindException ex, HttpServletRequest req) {
        ProblemDetail pd = problem(HttpStatus.BAD_REQUEST, req, "Не получилось прочитать параметры запроса: проверьте имена и типы (числа/даты).");
        List<ValidationFieldError> errors = new ArrayList<>();
        for (FieldError fe : ex.getBindingResult().getFieldErrors()) {
            errors.add(new ValidationFieldError(fe.getField(), fe.getDefaultMessage(), fe.getRejectedValue()));
        }
        pd.setProperty("errors", errors);
        return ResponseEntity.status(HttpStatus.BAD_REQUEST).body(pd);
    }

    @ExceptionHandler(ConstraintViolationException.class)
    public ResponseEntity<ProblemDetail> constraintViolation(ConstraintViolationException ex, HttpServletRequest req) {
        ProblemDetail pd = problem(HttpStatus.BAD_REQUEST, req, "Проверьте параметры запроса: есть ошибки валидации.");
        List<ConstraintViolationItem> errors = new ArrayList<>();
        for (ConstraintViolation<?> v : ex.getConstraintViolations()) {
            errors.add(
                    new ConstraintViolationItem(
                            v.getPropertyPath() != null ? v.getPropertyPath().toString() : null,
                            v.getMessage(),
                            v.getInvalidValue()));
        }
        pd.setProperty("errors", errors);
        return ResponseEntity.status(HttpStatus.BAD_REQUEST).body(pd);
    }

    @ExceptionHandler(MissingServletRequestParameterException.class)
    public ResponseEntity<ProblemDetail> missingParam(MissingServletRequestParameterException ex, HttpServletRequest req) {
        String detail = "Не хватает обязательного параметра запроса: " + ex.getParameterName() + " (" + ex.getParameterType() + ").";
        return ResponseEntity.status(HttpStatus.BAD_REQUEST).body(problem(HttpStatus.BAD_REQUEST, req, detail));
    }

    @ExceptionHandler(MethodArgumentTypeMismatchException.class)
    public ResponseEntity<ProblemDetail> typeMismatch(MethodArgumentTypeMismatchException ex, HttpServletRequest req) {
        String detail =
                "Неверный тип параметра: " + ex.getName()
                        + ". Ожидается " + (ex.getRequiredType() != null ? ex.getRequiredType().getSimpleName() : "другой тип")
                        + ", пришло: " + Objects.toString(ex.getValue(), "null") + ".";
        return ResponseEntity.status(HttpStatus.BAD_REQUEST).body(problem(HttpStatus.BAD_REQUEST, req, detail));
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<ProblemDetail> any(Exception ex, HttpServletRequest req) {
        // Fallback: клиенту — безопасное сообщение, в лог — полный stacktrace.
        log.error("Unhandled exception", ex);
        return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).body(problem(HttpStatus.INTERNAL_SERVER_ERROR, req, "Внутренняя ошибка сервера."));
    }

    /** PostgreSQL / Hibernate по-разному вставляют имя ограничения и формулировку duplicate key. */
    private static boolean isOkdPodServiceDuplicate(String haystackLower) {
        if (haystackLower.contains("uq_okd_pod_okd_container")) {
            return true;
        }
        if (haystackLower.contains("okd_pod")
                && (haystackLower.contains("duplicate key")
                        || haystackLower.contains("unique constraint")
                        || haystackLower.contains("already exists"))) {
            return true;
        }
        return haystackLower.contains("okd_id") && haystackLower.contains("container_id") && haystackLower.contains("unique");
    }

    private static String allCauseMessages(Throwable ex) {
        StringBuilder sb = new StringBuilder();
        for (Throwable t = ex; t != null; t = t.getCause()) {
            if (t.getMessage() != null) {
                sb.append(t.getMessage()).append('\n');
            }
        }
        return sb.toString();
    }

    private static String safeMsg(Throwable ex, String fallback) {
        if (ex == null) {
            return fallback;
        }
        String msg = ex.getMessage();
        if (msg == null || msg.isBlank()) {
            return fallback;
        }
        return msg;
    }

    private static ProblemDetail problem(HttpStatus status, HttpServletRequest req, String detail) {
        ProblemDetail pd = ProblemDetail.forStatusAndDetail(status, Objects.requireNonNullElse(detail, ""));
        pd.setTitle(status.getReasonPhrase());
        // Простые диагностические поля: они не раскрывают секреты, но помогают быстро искать проблему в логах.
        pd.setProperty("path", req != null ? req.getRequestURI() : null);
        pd.setProperty("ts", Instant.now().toString());
        return pd;
    }
}
