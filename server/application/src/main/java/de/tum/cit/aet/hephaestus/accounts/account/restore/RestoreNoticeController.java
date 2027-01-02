package de.tum.cit.aet.hephaestus.accounts.account.restore;

import de.tum.cit.aet.hephaestus.accounts.account.principal.CurrentAccount;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@ConditionalOnServerRole
@RequiredArgsConstructor
@Validated
@RequestMapping("/user/restore-notice")
@Tag(name = "Account")
@PreAuthorize("isAuthenticated()")
@WorkspaceAgnostic("The restore notice belongs to the authenticated account")
public class RestoreNoticeController {
    private final RestoreNotices notices;

    @GetMapping
    @Operation(summary = "Read the notice of the last restore", operationId = "getRestoreNotice")
    @ApiResponse(
            responseCode = "200",
            description = "The notice",
            content = @Content(schema = @Schema(implementation = RestoreNoticeDTO.class)))
    @ApiResponse(
            responseCode = "204",
            description = "The instance was never restored, or the account is newer than the restore",
            content = @Content)
    public ResponseEntity<RestoreNoticeDTO> read() {
        return respond(notices.read(CurrentAccount.requireId()));
    }

    @PutMapping
    @Operation(
            summary = "Dismiss the notice of the last restore",
            description = "Hides the notice on every device. A restoredAt of an older restore changes nothing.",
            operationId = "dismissRestoreNotice")
    @ApiResponse(
            responseCode = "200",
            description = "The notice",
            content = @Content(schema = @Schema(implementation = RestoreNoticeDTO.class)))
    @ApiResponse(
            responseCode = "204",
            description = "The instance was never restored, or the account is newer than the restore",
            content = @Content)
    public ResponseEntity<RestoreNoticeDTO> dismiss(@Valid @RequestBody DismissRestoreNoticeRequestDTO request) {
        return respond(notices.dismiss(CurrentAccount.requireId(), request.restoredAt()));
    }

    private static ResponseEntity<RestoreNoticeDTO> respond(Optional<RestoreNoticeDTO> notice) {
        return notice.map(ResponseEntity::ok)
                .orElseGet(() -> ResponseEntity.noContent().build());
    }
}
