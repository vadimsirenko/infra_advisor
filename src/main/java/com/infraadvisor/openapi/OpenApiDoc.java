package com.infraadvisor.openapi;

import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Повторяющиеся описания HTTP-ответов для Swagger/OpenAPI. Ошибки в этом API обычно отдаются как {@code
 * ProblemDetail} (см. {@code com.infraadvisor.exception.GlobalExceptionHandler}).
 */
public final class OpenApiDoc {

    private OpenApiDoc() {}

    @Target(ElementType.METHOD)
    @Retention(RetentionPolicy.RUNTIME)
    @Documented
    @ApiResponses({
        @ApiResponse(responseCode = "200", description = "Успешное выполнение."),
        @ApiResponse(responseCode = "500", description = "Внутренняя ошибка сервера.")
    })
    public @interface Ok200 {}

    @Target(ElementType.METHOD)
    @Retention(RetentionPolicy.RUNTIME)
    @Documented
    @ApiResponses({
        @ApiResponse(responseCode = "200", description = "Успех."),
        @ApiResponse(responseCode = "400", description = "Некорректные параметры или диапазон limit (ProblemDetail)."),
        @ApiResponse(responseCode = "500", description = "Внутренняя ошибка сервера.")
    })
    public @interface ListWithLimit {}

    @Target(ElementType.METHOD)
    @Retention(RetentionPolicy.RUNTIME)
    @Documented
    @ApiResponses({
        @ApiResponse(responseCode = "200", description = "Объект в теле ответа."),
        @ApiResponse(responseCode = "404", description = "Объект не найден (ProblemDetail)."),
        @ApiResponse(responseCode = "500", description = "Внутренняя ошибка сервера.")
    })
    public @interface GetById {}

    @Target(ElementType.METHOD)
    @Retention(RetentionPolicy.RUNTIME)
    @Documented
    @ApiResponses({
        @ApiResponse(responseCode = "200", description = "Операция успешна."),
        @ApiResponse(responseCode = "400", description = "Ошибка валидации или неверный JSON (ProblemDetail)."),
        @ApiResponse(responseCode = "404", description = "Связанная сущность не найдена (ProblemDetail)."),
        @ApiResponse(responseCode = "409", description = "Конфликт данных (ProblemDetail)."),
        @ApiResponse(responseCode = "500", description = "Внутренняя ошибка сервера.")
    })
    public @interface Mutate200 {}

    @Target(ElementType.METHOD)
    @Retention(RetentionPolicy.RUNTIME)
    @Documented
    @ApiResponses({
        @ApiResponse(responseCode = "201", description = "Ресурс создан."),
        @ApiResponse(responseCode = "400", description = "Некорректный запрос (ProblemDetail)."),
        @ApiResponse(responseCode = "404", description = "Связанная сущность не найдена (ProblemDetail)."),
        @ApiResponse(responseCode = "409", description = "Конфликт (например запись уже есть, ProblemDetail)."),
        @ApiResponse(responseCode = "500", description = "Внутренняя ошибка сервера.")
    })
    public @interface Created201 {}

    @Target(ElementType.METHOD)
    @Retention(RetentionPolicy.RUNTIME)
    @Documented
    @ApiResponses({
        @ApiResponse(responseCode = "204", description = "Удалено; тела ответа обычно нет (см. аннотацию метода)."),
        @ApiResponse(responseCode = "404", description = "Не найдено (ProblemDetail), если метод это проверяет."),
        @ApiResponse(responseCode = "500", description = "Внутренняя ошибка сервера.")
    })
    public @interface Delete204 {}

    @Target(ElementType.METHOD)
    @Retention(RetentionPolicy.RUNTIME)
    @Documented
    @ApiResponses({
        @ApiResponse(responseCode = "200", description = "Результат анализа или отчёта."),
        @ApiResponse(responseCode = "400", description = "Некорректные параметры (ProblemDetail)."),
        @ApiResponse(responseCode = "500", description = "Внутренняя ошибка сервера.")
    })
    public @interface AnalyzeOrReport {}

    /** GET с обязательными/строгими query-параметрами (даты, пагинация и т.п.). */
    @Target(ElementType.METHOD)
    @Retention(RetentionPolicy.RUNTIME)
    @Documented
    @ApiResponses({
        @ApiResponse(responseCode = "200", description = "Успех."),
        @ApiResponse(responseCode = "400", description = "Некорректные query-параметры или диапазон (ProblemDetail)."),
        @ApiResponse(responseCode = "500", description = "Внутренняя ошибка сервера.")
    })
    public @interface QueryGet {}
}
