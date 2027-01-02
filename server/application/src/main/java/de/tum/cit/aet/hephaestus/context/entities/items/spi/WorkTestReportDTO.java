package de.tum.cit.aet.hephaestus.context.entities.items.spi;

import java.util.List;
import org.jspecify.annotations.NonNull;

public record WorkTestReportDTO(
        @NonNull String sha,
        @NonNull Integer total,
        @NonNull Integer passed,
        @NonNull Integer failed,
        @NonNull Integer skipped,
        @NonNull Integer errors,
        @NonNull Boolean partial,
        @NonNull List<WorkTestSuiteDTO> suites) {}
