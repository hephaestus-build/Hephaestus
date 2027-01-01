package de.tum.cit.aet.hephaestus.accounts.privacy.export;

import de.tum.cit.aet.hephaestus.accounts.auth.AccountDirectoryService;
import de.tum.cit.aet.hephaestus.accounts.auth.audit.AuthEventRepository;
import java.time.Instant;
import java.util.List;
import org.jspecify.annotations.Nullable;

/** The fields of the current account. Credentials, keys and authorization state never enter the file. */
public record ExportBundle(
        Profile account,
        List<Identity> identities,
        List<String> featureFlags,
        Preferences preferences,
        List<AuthEventRepository.Entry> authEvents,
        AccountDirectoryService.@Nullable Choice aiChoice,
        List<Passkey> passkeys) {
    public record Passkey(
            String label,
            @Nullable Instant createdAt,
            @Nullable Instant lastUsedAt) {}

    public record Profile(
            String id,
            String displayName,
            @Nullable String primaryEmail,
            @Nullable String timeZone,
            // appRole intentionally omitted: it is controller-assigned authorization state, NOT
            // data the
            // subject "provided" under GDPR Art. 20(1) — out of portability scope. (Admin views
            // surface it
            // elsewhere.) `status` is kept: it is the subject's own account-lifecycle state.
            String status,
            Instant createdAt,
            boolean passkeyProtectionEnabled) {}

    public record Identity(
            String provider,
            String subject,
            @Nullable String login,
            @Nullable String displayName,
            // What an OpenID Connect provider's identifier claim said at the last sign-in.
            @Nullable String identifier,
            Instant linkedAt,
            @Nullable Instant lastLoginAt) {}

    public record Preferences(
            boolean participateInResearch, boolean practiceFeedbackDeliveryEnabled, boolean publicActivityVisible) {}
}
