package com.infraadvisor.controller;

import com.infraadvisor.domain.TagEntity;
import com.infraadvisor.dto.InfraDtos.TagCreateBody;
import com.infraadvisor.dto.InfraDtos.TagPutBody;
import com.infraadvisor.dto.InfraDtos.TagRow;
import com.infraadvisor.exception.ConflictException;
import com.infraadvisor.exception.NotFoundException;
import com.infraadvisor.openapi.OpenApiDoc;
import com.infraadvisor.repository.TagRepository;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequiredArgsConstructor
@Tag(name = "Тэги", description = "Справочник тэгов (CRUD).")
public class TagWebController {

    private final TagRepository tagRepository;
    private final JdbcTemplate jdbc;

    @Operation(summary = "Список тэгов")
    @OpenApiDoc.Ok200
    @GetMapping({"/tags", "/tags/"})
    public List<TagRow> listTags() {
        return tagRepository.findAll().stream().map(TagWebController::toRow).toList();
    }

    @Operation(summary = "Создать тэг")
    @OpenApiDoc.Created201
    @PostMapping("/tags")
    @ResponseStatus(HttpStatus.CREATED)
    public TagRow create(@RequestBody TagCreateBody body) {
        if (body.code() == null || body.code().isBlank()) {
            throw new IllegalArgumentException("Поле code обязательно");
        }
        TagEntity t = new TagEntity();
        t.setCode(body.code().trim());
        return toRow(tagRepository.save(t));
    }

    @Operation(summary = "Обновить тэг (полностью)")
    @OpenApiDoc.Mutate200
    @PutMapping("/tags/{id}")
    public TagRow put(@PathVariable int id, @RequestBody TagPutBody body) {
        TagEntity ex = tagRepository.findById(id).orElseThrow(() -> new NotFoundException("tag"));
        if (body.code() == null || body.code().isBlank()) {
            throw new IllegalArgumentException("Поле code обязательно");
        }
        ex.setCode(body.code().trim());
        return toRow(tagRepository.save(ex));
    }

    @Operation(summary = "Удалить тэг")
    @OpenApiDoc.Delete204
    @DeleteMapping("/tags/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@PathVariable int id) {
        // По требованию UI: тэг можно удалить только если он ни с чем не связан.
        boolean used =
                Boolean.TRUE.equals(
                        jdbc.queryForObject(
                                """
                                SELECT EXISTS (
                                  SELECT 1 FROM virtual_machine_tag WHERE tag_id = ?
                                  UNION ALL
                                  SELECT 1 FROM okd_tag WHERE tag_id = ?
                                  UNION ALL
                                  SELECT 1 FROM container_tag WHERE tag_id = ?
                                  UNION ALL
                                  SELECT 1 FROM metric_catalog_tag WHERE tag_id = ?
                                  UNION ALL
                                  SELECT 1 FROM recommendation_rule_tag WHERE tag_id = ?
                                )
                                """,
                                Boolean.class,
                                id,
                                id,
                                id,
                                id,
                                id));
        if (used) {
            throw new ConflictException("Нельзя удалить тэг: он привязан к объектам/метрикам/правилам. Сначала отвяжите.");
        }
        tagRepository.deleteById(id);
    }

    private static TagRow toRow(TagEntity t) {
        return new TagRow(t.getId(), t.getCode());
    }
}

