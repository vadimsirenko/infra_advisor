package com.infraadvisor.controller;

import com.infraadvisor.dto.InfraDtos.SetTagsBody;
import com.infraadvisor.openapi.OpenApiDoc;
import com.infraadvisor.service.TagLinkService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/**
 * Привязка тэгов к объектам.
 *
 * <p>Установка тэгов происходит «полным списком»: что передали, то и будет на объекте.
 */
@RestController
@RequiredArgsConstructor
@Tag(name = "Тэги", description = "Привязка тэгов к инфраструктуре, метрикам и правилам.")
public class TagLinksWebController {

    private final TagLinkService tagLinkService;

    @Operation(summary = "Установить тэги для VM")
    @OpenApiDoc.Mutate200
    @PutMapping("/virtual-machine/{id}/tags")
    public void setVmTags(@PathVariable int id, @RequestBody SetTagsBody body) {
        tagLinkService.setVmTags(id, body != null ? body.tagCodes() : null);
    }

    @Operation(summary = "Установить тэги для OKD")
    @OpenApiDoc.Mutate200
    @PutMapping("/okd/{id}/tags")
    public void setOkdTags(@PathVariable int id, @RequestBody SetTagsBody body) {
        tagLinkService.setOkdTags(id, body != null ? body.tagCodes() : null);
    }

    @Operation(summary = "Установить тэги для контейнера (service)")
    @OpenApiDoc.Mutate200
    @PutMapping("/service/{id}/tags")
    public void setServiceTags(@PathVariable int id, @RequestBody SetTagsBody body) {
        tagLinkService.setContainerTags(id, body != null ? body.tagCodes() : null);
    }

    @Operation(summary = "Установить тэги для метрики каталога")
    @OpenApiDoc.Mutate200
    @PutMapping("/metric-catalog/{id}/tags")
    public void setMetricTags(@PathVariable int id, @RequestBody SetTagsBody body) {
        tagLinkService.setMetricTags(id, body != null ? body.tagCodes() : null);
    }

    @Operation(summary = "Установить тэги для правила рекомендации")
    @OpenApiDoc.Mutate200
    @PutMapping("/recommendation-rules/{id}/tags")
    public void setRuleTags(@PathVariable int id, @RequestBody SetTagsBody body) {
        tagLinkService.setRuleTags(id, body != null ? body.tagCodes() : null);
    }
}

