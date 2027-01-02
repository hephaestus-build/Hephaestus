package de.tum.cit.aet.hephaestus.mentoring.conversations.settings;

import de.tum.cit.aet.hephaestus.accounts.account.access.EarlierPasskeyCheckSuffices;
import de.tum.cit.aet.hephaestus.accounts.account.access.RecentSignInExempt;
import de.tum.cit.aet.hephaestus.accounts.account.access.RequireOrganizationAdmin;
import de.tum.cit.aet.hephaestus.accounts.account.principal.CurrentAccount;
import de.tum.cit.aet.hephaestus.platform.audit.AuditLedger;
import de.tum.cit.aet.hephaestus.platform.audit.Audited;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.NonNull;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** The organization admin's switch of Mentoring for every workspace of the organization. */
@RestController
@ConditionalOnServerRole
@RequestMapping("/admin/settings/mentoring")
@Tag(name = "Organization Settings")
@RequireOrganizationAdmin
@RequiredArgsConstructor
public class MentoringOrganizationController {
    private final MentoringOrganizationService settings;

    @Schema(description = "Whether Hephaestus talks with people in the workspaces of the organization")
    public record MentoringSwitchDTO(@NonNull @NotNull Boolean enabled) {}

    @GetMapping
    @Operation(operationId = "adminGetMentoring", summary = "Get whether Mentoring is on for this organization")
    public MentoringSwitchDTO get() {
        return new MentoringSwitchDTO(settings.enabled());
    }

    @PutMapping
    @Operation(operationId = "adminUpdateMentoring", summary = "Turn Mentoring on or off for this organization")
    @EarlierPasskeyCheckSuffices(
            reason =
                    "turning Mentoring off stops Hephaestus; turning it on asks for a new passkey check in the service")
    @RecentSignInExempt(
            reason =
                    "turning Mentoring off stops Hephaestus, and a sign-in prompt would delay it; turning it on asks in"
                            + " the service")
    @Audited(ledger = AuditLedger.AUTH_EVENT, type = "MENTORING_CHANGED")
    public MentoringSwitchDTO update(@Valid @RequestBody MentoringSwitchDTO change) {
        long actor = CurrentAccount.requireId();
        if (change.enabled()) settings.turnOn(actor);
        else settings.turnOff(actor);
        return change;
    }
}
