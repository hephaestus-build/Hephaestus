package de.tum.cit.aet.hephaestus.reviews.runs;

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

/** The organization admin's switch of Reviews for every workspace of the organization. */
@RestController
@ConditionalOnServerRole
@RequestMapping("/admin/settings/reviews")
@Tag(name = "Organization Settings")
@RequireOrganizationAdmin
@RequiredArgsConstructor
public class ReviewsOrganizationController {
    private final ReviewsOrganizationService settings;

    @Schema(description = "Whether Reviews start in the workspaces of the organization")
    public record ReviewsSwitchDTO(@NonNull @NotNull Boolean enabled) {}

    @GetMapping
    @Operation(operationId = "adminGetReviews", summary = "Get whether Reviews are on for this organization")
    public ReviewsSwitchDTO get() {
        return new ReviewsSwitchDTO(settings.enabled());
    }

    @PutMapping
    @Operation(operationId = "adminUpdateReviews", summary = "Turn Reviews on or off for this organization")
    @EarlierPasskeyCheckSuffices(
            reason = "turning Reviews off stops Hephaestus; turning it on asks for a new passkey check in the service")
    @RecentSignInExempt(
            reason = "turning Reviews off stops Hephaestus, and a sign-in prompt would delay it; turning it on asks in"
                    + " the service")
    @Audited(ledger = AuditLedger.AUTH_EVENT, type = "REVIEWS_CHANGED")
    public ReviewsSwitchDTO update(@Valid @RequestBody ReviewsSwitchDTO change) {
        long actor = CurrentAccount.requireId();
        if (change.enabled()) settings.turnOn(actor);
        else settings.turnOff(actor);
        return change;
    }
}
