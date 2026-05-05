package com.infraadvisor.dto;

import java.util.List;

/** Ответ REST импорта инфраструктуры из CSV. */
public final class InfraCsvImportDtos {

    private InfraCsvImportDtos() {}

    public record InfraCsvImportResponse(
            int rowsTotal,
            int rowsUnique,
            int skippedDuplicateInFile,
            int createdProducts,
            int createdPec,
            int createdOkd,
            int createdVm,
            int skippedOkdIdempotent,
            int skippedVmIdempotent,
            List<String> messages) {}
}
