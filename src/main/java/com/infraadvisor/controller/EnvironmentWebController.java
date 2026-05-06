package com.infraadvisor.controller;

import com.infraadvisor.domain.ContourType;
import com.infraadvisor.dto.DomainDtos;
import com.infraadvisor.dto.DomainDtos.EnvironmentCreateRequest;
import com.infraadvisor.dto.DomainDtos.EnvironmentRow;
import com.infraadvisor.dto.DomainDtos.EnvironmentUpdateRequest;
import com.infraadvisor.exception.NotFoundException;
import com.infraadvisor.openapi.OpenApiDoc;
import com.infraadvisor.repository.EnvironmentRepository;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.util.List;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * CRUD контуров (environment / {@link ContourType}).
 *
 * <p>Вынесено из бывшего монолитного {@code DomainWebController}.
 */
@RestController
@RequiredArgsConstructor
@Tag(name = "Домен", description = "Контуры (environment).")
public class EnvironmentWebController {

    private final EnvironmentRepository environmentRepository;

    @Operation(summary = "Список контуров (environment)")
    @OpenApiDoc.ListWithLimit
    @GetMapping({"/environment", "/environment/"})
    public List<EnvironmentRow> listEnv(@RequestParam(defaultValue = "500") int limit) {
        if (limit < 1 || limit > 5000) {
            throw new IllegalArgumentException("limit должен быть от 1 до 5000");
        }
        return environmentRepository.findAll(PageRequest.of(0, limit, Sort.by("id"))).getContent().stream()
                .map(DomainDtos::fromEnvironment)
                .collect(Collectors.toList());
    }

    @Operation(summary = "Контур по идентификатору")
    @OpenApiDoc.GetById
    @GetMapping("/environment/{id}")
    public EnvironmentRow getEnv(@PathVariable int id) {
        return DomainDtos.fromEnvironment(
                environmentRepository.findById(id).orElseThrow(() -> new NotFoundException("environment")));
    }

    @Operation(summary = "Создать контур")
    @OpenApiDoc.Mutate200
    @PostMapping("/environment")
    public EnvironmentRow createEnv(@RequestBody EnvironmentCreateRequest req) {
        if (req.code() == null || req.code().isBlank()) {
            throw new IllegalArgumentException("Поле code обязательно");
        }
        if (req.name() == null || req.name().isBlank()) {
            throw new IllegalArgumentException("Поле name обязательно");
        }
        ContourType e = new ContourType();
        e.setCode(req.code().trim());
        e.setName(req.name().trim());
        return DomainDtos.fromEnvironment(environmentRepository.save(e));
    }

    @Operation(summary = "Обновить контур (код и имя, частично)")
    @OpenApiDoc.Mutate200
    @PutMapping("/environment/{id}")
    public EnvironmentRow updateEnv(@PathVariable int id, @RequestBody EnvironmentUpdateRequest req) {
        ContourType ex = environmentRepository.findById(id).orElseThrow(() -> new NotFoundException("environment"));
        if (req.code() != null) {
            ex.setCode(req.code());
        }
        if (req.name() != null) {
            ex.setName(req.name());
        }
        return DomainDtos.fromEnvironment(environmentRepository.save(ex));
    }

    @Operation(summary = "Удалить контур")
    @OpenApiDoc.Delete204
    @DeleteMapping("/environment/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void deleteEnv(@PathVariable int id) {
        environmentRepository.deleteById(id);
    }
}
