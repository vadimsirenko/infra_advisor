package com.infraadvisor.service;

import com.infraadvisor.domain.MetricPoint;
import com.infraadvisor.repository.CollectTargetRepository;
import com.infraadvisor.repository.MetricPointRepository;
import jakarta.persistence.criteria.Predicate;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class MetricSeriesService {

    private final MetricPointRepository metricPointRepository;
    private final CollectTargetRepository collectTargetRepository;
    private final JdbcTemplate jdbc;

    @Transactional(readOnly = true)
    public List<MetricPoint> list(
            Integer containerId, Integer metricId, Instant fromTs, Instant toTs, int page, int size) {
        Integer collectTargetId = null;
        if (containerId != null) {
            // okd_container target is per (okd_id, container_id); infer okd_id from okd_pod for this container
            Integer okdId =
                    jdbc.query(
                                    "SELECT okd_id FROM okd_pod WHERE container_id = ? ORDER BY id DESC LIMIT 1",
                                    (rs, i) -> (Integer) rs.getObject(1),
                                    containerId)
                            .stream()
                            .findFirst()
                            .orElse(null);
            if (okdId != null) {
                collectTargetId =
                        collectTargetRepository
                                .findByContainerIdAndOkdIdAndInfraType(containerId, okdId, "okd_container")
                                .map(t -> t.getId())
                                .orElse(null);
            }
            // fallback for legacy DBs where collect_target was unique by container_id
            if (collectTargetId == null) {
                collectTargetId =
                        collectTargetRepository
                                .findByContainerIdAndInfraType(containerId, "okd_container")
                                .map(t -> t.getId())
                                .orElse(null);
            }
            if (collectTargetId == null) {
                return List.of();
            }
        }
        final Integer targetId = collectTargetId;
        LocalDate fromDate = fromTs == null ? null : fromTs.atOffset(ZoneOffset.UTC).toLocalDate();
        LocalDate toDate = toTs == null ? null : toTs.atOffset(ZoneOffset.UTC).toLocalDate();
        Specification<MetricPoint> spec =
                (root, query, cb) -> {
                    var id = root.get("id");
                    List<Predicate> ps = new ArrayList<>();
                    if (targetId != null) {
                        ps.add(cb.equal(id.get("collectTargetId"), targetId));
                    }
                    if (metricId != null) {
                        ps.add(cb.equal(id.get("metricId"), metricId));
                    }
                    if (fromDate != null) {
                        ps.add(cb.greaterThanOrEqualTo(id.get("metricDate"), fromDate));
                    }
                    if (toDate != null) {
                        ps.add(cb.lessThanOrEqualTo(id.get("metricDate"), toDate));
                    }
                    return ps.isEmpty() ? cb.conjunction() : cb.and(ps.toArray(Predicate[]::new));
                };

        // Важно: сортировка должна идти "с конца периода".
        // UI берёт "last" как последнее значение в массиве значений, и при лимите size
        // нам нужно гарантировать, что в ответ попадают самые свежие даты (иначе хвост диапазона отрезается,
        // и "last" становится не последним за период).
        //
        // При этом графики и "по дням" UI всё равно пересортирует у себя.
        Pageable pageable =
                PageRequest.of(
                        page,
                        size,
                        Sort.by(Sort.Direction.DESC, "id.metricDate")
                                .and(Sort.by(Sort.Direction.DESC, "ts")));
        return metricPointRepository.findAll(spec, pageable).getContent();
    }

    @Transactional(readOnly = true)
    public List<MetricPoint> listByCollectTarget(
            Integer collectTargetId, Integer metricId, Instant fromTs, Instant toTs, int page, int size) {
        if (collectTargetId == null) {
            return List.of();
        }
        LocalDate fromDate = fromTs == null ? null : fromTs.atOffset(ZoneOffset.UTC).toLocalDate();
        LocalDate toDate = toTs == null ? null : toTs.atOffset(ZoneOffset.UTC).toLocalDate();
        Specification<MetricPoint> spec =
                (root, query, cb) -> {
                    var id = root.get("id");
                    List<Predicate> ps = new ArrayList<>();
                    ps.add(cb.equal(id.get("collectTargetId"), collectTargetId));
                    if (metricId != null) {
                        ps.add(cb.equal(id.get("metricId"), metricId));
                    }
                    if (fromDate != null) {
                        ps.add(cb.greaterThanOrEqualTo(id.get("metricDate"), fromDate));
                    }
                    if (toDate != null) {
                        ps.add(cb.lessThanOrEqualTo(id.get("metricDate"), toDate));
                    }
                    return cb.and(ps.toArray(Predicate[]::new));
                };
        Pageable pageable =
                PageRequest.of(
                        page,
                        size,
                        Sort.by(Sort.Direction.DESC, "id.metricDate")
                                .and(Sort.by(Sort.Direction.DESC, "ts")));
        return metricPointRepository.findAll(spec, pageable).getContent();
    }
}
