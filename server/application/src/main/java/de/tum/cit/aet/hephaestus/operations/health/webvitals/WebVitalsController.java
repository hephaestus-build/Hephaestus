package de.tum.cit.aet.hephaestus.operations.health.webvitals;

import de.tum.cit.aet.hephaestus.accounts.account.access.RateLimit;
import de.tum.cit.aet.hephaestus.accounts.account.access.RateLimited;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.telemetry.WebVitalsDTOs.Navigation;
import de.tum.cit.aet.hephaestus.platform.telemetry.WebVitalsDTOs.Vital;
import de.tum.cit.aet.hephaestus.platform.telemetry.WebVitalsDTOs.WebVitalsReportDTO;
import de.tum.cit.aet.hephaestus.platform.telemetry.WebVitalsMetrics;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

/** Receives how page visits felt to signed-in readers, for the operator's metrics. Nothing is stored. */
@ConditionalOnServerRole
@ConditionalOnBooleanProperty(WebVitalsMetrics.ENABLED)
@RestController
@WorkspaceAgnostic("A measurement names no workspace, so no workspace sees another's visits")
@RequestMapping("/web-vitals")
@Tag(name = "Web vitals", description = "Page load and interaction timings from the browser")
@PreAuthorize("isAuthenticated()")
public class WebVitalsController {

    private static final double MAX_LAYOUT_SHIFT = 100;

    private final WebVitalsMetrics metrics;

    public WebVitalsController(WebVitalsMetrics metrics) {
        this.metrics = metrics;
    }

    @RateLimited(RateLimit.BROWSER_REPORTS)
    @PostMapping
    @Operation(summary = "Record the measurements of one page visit", operationId = "reportWebVitals")
    @ApiResponse(responseCode = "204", description = "Measurements recorded")
    @ApiResponse(
            responseCode = "400",
            description =
                    "A measurement names an unknown vital, navigation, page or region, is out of range, or is the time to first byte of a route view")
    @ApiResponse(responseCode = "401", description = "Not signed in")
    @ApiResponse(responseCode = "413", description = "The report is larger than 8 KiB")
    public ResponseEntity<Void> report(@Valid @RequestBody WebVitalsReportDTO report) {
        if (!isPlausible(report)) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST, "The report holds a measurement that no page can produce.");
        }
        report.vitals().forEach(metrics::record);
        return ResponseEntity.noContent().build();
    }

    /** A route view loads no document, so it has no time to first byte, and a layout shift score above 100 is no real page. */
    private static boolean isPlausible(WebVitalsReportDTO report) {
        return report.vitals().stream()
                .noneMatch(vital -> (vital.vital() == Vital.TTFB && vital.navigation() == Navigation.ROUTE)
                        || (vital.vital() == Vital.CLS && vital.value() > MAX_LAYOUT_SHIFT));
    }
}
