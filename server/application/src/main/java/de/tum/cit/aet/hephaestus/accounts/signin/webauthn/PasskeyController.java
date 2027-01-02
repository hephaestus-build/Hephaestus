package de.tum.cit.aet.hephaestus.accounts.signin.webauthn;

import de.tum.cit.aet.hephaestus.accounts.account.access.RateLimit;
import de.tum.cit.aet.hephaestus.accounts.account.access.RateLimited;
import de.tum.cit.aet.hephaestus.accounts.account.access.RecentSignInExempt;
import de.tum.cit.aet.hephaestus.accounts.account.principal.CurrentAccount;
import de.tum.cit.aet.hephaestus.platform.audit.AuditExempt;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@ConditionalOnServerRole
@RequestMapping("/user/passkeys")
@PreAuthorize("isAuthenticated()")
@Tag(name = "Passkeys")
@RequiredArgsConstructor
public class PasskeyController {
    private final PasskeyService service;
    private final PasskeyChallengeStore challenges;

    public record RegisterPasskeyRequestDTO(
            @NotNull UUID challengeId,
            @NotBlank @Size(max = 65536) String credentialJson,
            @NotBlank @Size(max = 100) String label) {
        @Override
        public String toString() {
            return "RegisterPasskeyRequestDTO[challengeId=" + challengeId + ", credentialJson=***, label=" + label
                    + "]";
        }
    }

    public record VerifyPasskeyRequestDTO(
            @NotNull UUID challengeId,
            @NotBlank @Size(max = 65536) String credentialJson) {
        @Override
        public String toString() {
            return "VerifyPasskeyRequestDTO[challengeId=" + challengeId + ", credentialJson=***]";
        }
    }

    public record PasskeyProtectionRequestDTO(@NotNull Boolean enabled) {}

    public record RecoverPasskeyRequestDTO(
            @NotBlank @Size(max = 256) String code) {
        @Override
        public String toString() {
            return "RecoverPasskeyRequestDTO[code=***]";
        }
    }

    @GetMapping
    @Operation(operationId = "getPasskeyStatus", summary = "Get passkey settings")
    public PasskeyService.PasskeyStatusDTO status() {
        return service.status(CurrentAccount.requireId());
    }

    @AuditExempt(reason = "PasskeyService records credential changes and verification")
    @RateLimited(RateLimit.PASSKEY)
    @PostMapping("/registration-options")
    @Operation(operationId = "getPasskeyRegistrationOptions", summary = "Start passkey enrollment")
    public PasskeyService.PasskeyOptionsDTO registrationOptions() {
        return service.registrationOptions(CurrentAccount.requireId());
    }

    @AuditExempt(reason = "PasskeyService records credential changes and verification")
    @RateLimited(RateLimit.PASSKEY)
    @PostMapping
    @Operation(operationId = "registerPasskey", summary = "Register a passkey")
    public void register(@Valid @RequestBody RegisterPasskeyRequestDTO body) {
        Long accountId = CurrentAccount.requireId();
        String options = challenges.consume(body.challengeId(), accountId, CurrentAccount.requireJti(), "REGISTER");
        service.register(accountId, options, body.credentialJson(), body.label());
    }

    @AuditExempt(reason = "PasskeyService records credential changes and verification")
    @RateLimited(RateLimit.PASSKEY)
    @PostMapping("/verification-options")
    @Operation(operationId = "getPasskeyVerificationOptions", summary = "Start passkey verification")
    public PasskeyService.PasskeyOptionsDTO verificationOptions() {
        return service.verificationOptions(CurrentAccount.requireId());
    }

    @AuditExempt(reason = "PasskeyService records credential changes and verification")
    @RateLimited(RateLimit.PASSKEY)
    @PostMapping("/verification")
    @Operation(operationId = "verifyPasskey", summary = "Verify a passkey for this browser session")
    public void verify(
            @Valid @RequestBody VerifyPasskeyRequestDTO body,
            HttpServletRequest request,
            HttpServletResponse response) {
        Long accountId = CurrentAccount.requireId();
        String options = challenges.consume(body.challengeId(), accountId, CurrentAccount.requireJti(), "VERIFY");
        service.verify(accountId, options, body.credentialJson(), request, response);
    }

    @AuditExempt(reason = "PasskeyService records protection changes")
    @RateLimited(RateLimit.PASSKEY)
    @PatchMapping("/protection")
    @Operation(operationId = "updatePasskeyProtection", summary = "Update personal admin protection")
    public void protection(
            @Valid @RequestBody PasskeyProtectionRequestDTO body,
            HttpServletRequest request,
            HttpServletResponse response) {
        service.protection(CurrentAccount.requireId(), body.enabled(), request, response);
    }

    @AuditExempt(reason = "PasskeyService records credential removal")
    @RecentSignInExempt(reason = "removes one passkey, which the person can register again")
    @RateLimited(RateLimit.PASSKEY)
    @DeleteMapping("/{credentialId}")
    @Operation(operationId = "removePasskey", summary = "Remove a passkey")
    public void remove(@PathVariable String credentialId, HttpServletRequest request, HttpServletResponse response) {
        service.remove(CurrentAccount.requireId(), credentialId, request, response);
    }

    @AuditExempt(reason = "PasskeyService records credential changes and verification")
    @RateLimited(RateLimit.PASSKEY)
    @PostMapping("/recovery-codes")
    @Operation(operationId = "createPasskeyRecoveryCodes", summary = "Replace passkey recovery codes")
    public PasskeyService.PasskeyRecoveryCodesDTO codes() {
        return service.createRecoveryCodes(CurrentAccount.requireId());
    }

    @AuditExempt(reason = "PasskeyService records credential changes and verification")
    @RateLimited(RateLimit.PASSKEY)
    @PostMapping("/recovery")
    @Operation(operationId = "recoverPasskeys", summary = "Start restricted passkey recovery")
    public void recover(
            @Valid @RequestBody RecoverPasskeyRequestDTO body,
            HttpServletRequest request,
            HttpServletResponse response) {
        service.recover(CurrentAccount.requireId(), body.code(), request, response);
    }
}
