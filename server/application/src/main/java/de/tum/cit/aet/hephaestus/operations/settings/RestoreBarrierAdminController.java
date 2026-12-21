package de.tum.cit.aet.hephaestus.operations.settings;

import de.tum.cit.aet.hephaestus.accounts.access.RequireInstanceAdmin;
import de.tum.cit.aet.hephaestus.accounts.access.RequiresRecentSignIn;
import de.tum.cit.aet.hephaestus.accounts.audited.AuditLedger;
import de.tum.cit.aet.hephaestus.accounts.audited.Audited;
import de.tum.cit.aet.hephaestus.accounts.auth.audit.AuthEvent;
import de.tum.cit.aet.hephaestus.accounts.auth.audit.AuthEventLogger;
import de.tum.cit.aet.hephaestus.accounts.auth.web.CurrentAccount;
import de.tum.cit.aet.hephaestus.delivery.action.RestoreBarrierReport;
import de.tum.cit.aet.hephaestus.delivery.action.RestoreBarrierReport.RestoreBarrierDTO;
import de.tum.cit.aet.hephaestus.delivery.action.RestoreChecks;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import java.util.LinkedHashMap;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.ObjectMapper;

/** The restore barrier for an instance admin: what it holds and checked, and a stop for checks that cannot end. */
@RestController
@ConditionalOnServerRole
@RequestMapping("/admin/restore-barrier")
@Tag(name = "Restore Barrier", description = "The sends that a database restore held, and their checks")
@RequireInstanceAdmin
@RequiredArgsConstructor
public class RestoreBarrierAdminController {
    private final RestoreBarrierReport report;
    private final RestoreChecks checks;
    private final AuthEventLogger audit;
    private final ObjectMapper mapper;

    public record RestoreChecksStoppedDTO(
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
            int stopped,

            @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
            long stillPending) {}

    @GetMapping
    @Operation(operationId = "adminGetRestoreBarrier", summary = "Get the restore barrier and the sends it marked")
    public RestoreBarrierDTO get(
            @RequestParam(required = false) @Nullable String cursor,
            @RequestParam(defaultValue = "" + RestoreBarrierReport.PAGE) @Min(1) @Max(RestoreBarrierReport.PAGE)
                    int size) {
        return report.read(cursor, size);
    }

    /**
     * Ends each pending check as unproven: its send never goes out. A call that ends nothing writes no audit row,
     * because nothing changed.
     */
    @PostMapping("/stop-checks")
    @RequiresRecentSignIn
    @Audited(ledger = AuditLedger.AUTH_EVENT, type = "RESTORE_CHECKS_STOPPED")
    @Operation(operationId = "adminStopRestoreChecks", summary = "End the pending restore checks as unproven")
    public RestoreChecksStoppedDTO stopChecks() {
        var result = checks.stopChecks();
        if (result.stopped() > 0)
            audit.event(AuthEvent.EventType.RESTORE_CHECKS_STOPPED, AuthEvent.Result.SUCCESS)
                    .actingAccount(CurrentAccount.requireId())
                    .details(mapper.writeValueAsString(details(result)))
                    .record();
        return new RestoreChecksStoppedDTO(result.stopped(), result.stillPending());
    }

    private static Map<String, Object> details(RestoreChecks.Stopped result) {
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("stopped", result.stopped());
        details.put("stillPending", result.stillPending());
        return details;
    }
}
