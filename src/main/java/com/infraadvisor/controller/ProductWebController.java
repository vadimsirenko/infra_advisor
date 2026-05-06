package com.infraadvisor.controller;

import com.infraadvisor.domain.Application;
import com.infraadvisor.dto.DomainDtos;
import com.infraadvisor.dto.DomainDtos.ProductCreateRequest;
import com.infraadvisor.dto.DomainDtos.ProductPatchRequest;
import com.infraadvisor.dto.DomainDtos.ProductRow;
import com.infraadvisor.exception.NotFoundException;
import com.infraadvisor.openapi.OpenApiDoc;
import com.infraadvisor.repository.ProductRepository;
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
 * CRUD продуктов (сущность {@link Application} в БД).
 *
 * <p>Вынесено из бывшего монолитного {@code DomainWebController}.
 */
@RestController
@RequiredArgsConstructor
@Tag(name = "Домен", description = "Продукты (application).")
public class ProductWebController {

    private final ProductRepository productRepository;

    @Operation(summary = "Список продуктов")
    @OpenApiDoc.ListWithLimit
    @GetMapping({"/product", "/product/"})
    public List<ProductRow> listProducts(@RequestParam(defaultValue = "500") int limit) {
        if (limit < 1 || limit > 5000) {
            throw new IllegalArgumentException("limit должен быть от 1 до 5000");
        }
        return productRepository.findAll(PageRequest.of(0, limit, Sort.by("id"))).getContent().stream()
                .map(DomainDtos::fromApplication)
                .collect(Collectors.toList());
    }

    @Operation(summary = "Продукт по идентификатору")
    @OpenApiDoc.GetById
    @GetMapping("/product/{id}")
    public ProductRow getProduct(@PathVariable int id) {
        return DomainDtos.fromApplication(
                productRepository.findById(id).orElseThrow(() -> new NotFoundException("product")));
    }

    @Operation(summary = "Создать продукт")
    @OpenApiDoc.Mutate200
    @PostMapping("/product")
    public ProductRow createProduct(@RequestBody ProductCreateRequest req) {
        if (req.code() == null || req.code().isBlank()) {
            throw new IllegalArgumentException("Поле code обязательно");
        }
        if (req.name() == null || req.name().isBlank()) {
            throw new IllegalArgumentException("Поле name обязательно");
        }
        Application p = new Application();
        p.setCode(req.code().trim());
        p.setName(req.name().trim());
        p.setDescription(req.description());
        return DomainDtos.fromApplication(productRepository.save(p));
    }

    @Operation(summary = "Обновить продукт (частично)")
    @OpenApiDoc.Mutate200
    @PutMapping("/product/{id}")
    public ProductRow updateProduct(@PathVariable int id, @RequestBody ProductPatchRequest req) {
        Application ex = productRepository.findById(id).orElseThrow(() -> new NotFoundException("product"));
        if (req.code() != null) {
            ex.setCode(req.code());
        }
        if (req.name() != null) {
            ex.setName(req.name());
        }
        ex.setDescription(req.description());
        return DomainDtos.fromApplication(productRepository.save(ex));
    }

    @Operation(summary = "Удалить продукт")
    @OpenApiDoc.Delete204
    @DeleteMapping("/product/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void deleteProduct(@PathVariable int id) {
        productRepository.deleteById(id);
    }
}
