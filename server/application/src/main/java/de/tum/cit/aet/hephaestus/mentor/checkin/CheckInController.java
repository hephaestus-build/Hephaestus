package de.tum.cit.aet.hephaestus.mentor.checkin;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonAct;
import de.tum.cit.aet.hephaestus.mentor.checkin.CheckInRejectedException.Reason;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@ConditionalOnServerRole
@RequiredArgsConstructor
@Validated
@RequestMapping("/user/check-ins")
@Tag(name = "Account")
@PreAuthorize("isAuthenticated()")
@WorkspaceAgnostic("A check-in belongs to the authenticated account")
public class CheckInController {
    private final CheckIns checkIns;

    @GetMapping
    @Operation(summary = "List your check-ins, newest first", operationId = "listCheckIns")
    public List<CheckInDTO> list() {
        return checkIns.list(PersonAct.fromPrincipal());
    }

    /** Hephaestus sends no check-in, so it agrees none. The operation stays, so an older page hears why. */
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(summary = "Agree a weekly check-in", operationId = "createCheckIn")
    @ApiResponse(
            responseCode = "409",
            description = "Hephaestus does not send check-ins (check-in.rejected.not-available). Nothing was saved",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    public CheckInDTO create(@Valid @RequestBody CreateCheckInRequestDTO request) {
        throw new CheckInRejectedException(Reason.NOT_AVAILABLE);
    }

    @PatchMapping("/{checkInId}")
    @Operation(summary = "Pause, resume, stop or reschedule your check-in", operationId = "updateCheckIn")
    @ApiResponse(
            responseCode = "200",
            description = "The check-in as it is now",
            content = @Content(schema = @Schema(implementation = CheckInDTO.class)))
    @ApiResponse(
            responseCode = "409",
            description = "The revision is stale (check-in.rejected.stale-revision), or the check-in is stopped"
                    + " (check-in.rejected.stopped). Nothing changed",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    public CheckInDTO update(@PathVariable UUID checkInId, @Valid @RequestBody UpdateCheckInRequestDTO request) {
        return checkIns.update(PersonAct.fromPrincipal(), checkInId, request);
    }
}
