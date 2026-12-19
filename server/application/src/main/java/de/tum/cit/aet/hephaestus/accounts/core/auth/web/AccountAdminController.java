package de.tum.cit.aet.hephaestus.accounts.core.auth.web;

import de.tum.cit.aet.hephaestus.accounts.core.auth.AccountService;
import de.tum.cit.aet.hephaestus.accounts.core.auth.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.core.auth.domain.Account.AppRole;
import de.tum.cit.aet.hephaestus.accounts.core.auth.domain.Account.Status;
import de.tum.cit.aet.hephaestus.core.AuditLedger;
import de.tum.cit.aet.hephaestus.core.Audited;
import de.tum.cit.aet.hephaestus.core.RequireInstanceAdmin;
import de.tum.cit.aet.hephaestus.core.RequiresRecentSignIn;
import de.tum.cit.aet.hephaestus.core.auth.web.CurrentAccount;
import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.core.web.OffsetPageDTO;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.media.Schema.RequiredMode;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import java.util.Objects;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Instance-admin account management. */
@ConditionalOnServerRole
@RestController
@RequestMapping("/admin/users")
@Tag(name = "Admin")
@RequireInstanceAdmin
public class AccountAdminController {

    private final AccountService accountService;

    public AccountAdminController(AccountService accountService) {
        this.accountService = accountService;
    }

    public record AdminAccountViewDTO(
            Long id,
            String displayName,
            @Nullable String primaryEmail,
            @NonNull AppRole appRole,
            @NonNull Status status) {}

    public record UpdateAccountRequestDTO(@Nullable String appRole) {}

    /** {@code BLOCKED} blocks the account; {@code ACTIVE} unblocks it. */
    public record UpdateAccountStatusRequestDTO(@NotNull UpdateAccountStatusRequestDTO.TargetStatus status) {
        public enum TargetStatus {
            ACTIVE,
            BLOCKED,
        }
    }

    public record RevokeSessionsResultDTO(
            @Schema(requiredMode = RequiredMode.REQUIRED) int revoked) {}

    @GetMapping
    @Operation(summary = "List accounts (paged)", operationId = "adminListUsers")
    public ResponseEntity<OffsetPageDTO<AdminAccountViewDTO>> list(
            @RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "50") int size) {
        return ResponseEntity.ok(
                OffsetPageDTO.from(accountService.adminList(page, size).map(AccountAdminController::toView)));
    }

    @PatchMapping("/{id}")
    @Operation(summary = "Update an account's app role", operationId = "adminUpdateUser")
    @RequiresRecentSignIn
    @Audited(ledger = AuditLedger.AUTH_EVENT, type = "APP_ROLE_CHANGED")
    public ResponseEntity<AdminAccountViewDTO> update(
            @PathVariable Long id, @Valid @RequestBody UpdateAccountRequestDTO body) {
        Account account = accountService.adminSetRole(id, body.appRole(), CurrentAccount.requireId());
        return ResponseEntity.ok(toView(account));
    }

    @PatchMapping("/{id}/status")
    @Operation(
            summary = "Block an account, which ends its sessions and refuses its sign-in, or unblock it",
            operationId = "adminUpdateUserStatus")
    @RequiresRecentSignIn
    @Audited(ledger = AuditLedger.AUTH_EVENT, type = "ACCOUNT_STATUS_CHANGED")
    public ResponseEntity<AdminAccountViewDTO> updateStatus(
            @PathVariable Long id, @Valid @RequestBody UpdateAccountStatusRequestDTO body) {
        Status target = switch (body.status()) {
            case ACTIVE -> Status.ACTIVE;
            case BLOCKED -> Status.BLOCKED;
        };
        Account account = accountService.adminSetStatus(id, target, CurrentAccount.requireId());
        return ResponseEntity.ok(toView(account));
    }

    @DeleteMapping("/{id}/sessions")
    @Operation(
            summary = "Force sign-out: revoke all of an account's active sessions",
            operationId = "adminRevokeUserSessions")
    @RequiresRecentSignIn
    @Audited(ledger = AuditLedger.AUTH_EVENT, type = "JWT_REVOKED")
    public ResponseEntity<RevokeSessionsResultDTO> revokeSessions(@PathVariable Long id) {
        int revoked = accountService.adminRevokeAllSessions(id, CurrentAccount.requireId());
        return ResponseEntity.ok(new RevokeSessionsResultDTO(revoked));
    }

    private static AdminAccountViewDTO toView(Account a) {
        return new AdminAccountViewDTO(
                Objects.requireNonNull(a.getId()),
                a.getDisplayName(),
                a.getPrimaryEmail(),
                a.getAppRole(),
                a.getStatus());
    }
}
