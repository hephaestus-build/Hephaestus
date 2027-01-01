package de.tum.cit.aet.hephaestus.accounts.privacy.export;

import de.tum.cit.aet.hephaestus.accounts.account.auth.AccountDirectoryService;
import de.tum.cit.aet.hephaestus.accounts.account.auth.AccountService;
import de.tum.cit.aet.hephaestus.accounts.account.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.account.domain.AccountFeatureRepository;
import de.tum.cit.aet.hephaestus.accounts.account.spi.AccountPreferencesQuery;
import de.tum.cit.aet.hephaestus.accounts.account.spi.ResearchParticipationQuery;
import de.tum.cit.aet.hephaestus.accounts.identities.domain.Identity;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.GitProviderRegistry;
import de.tum.cit.aet.hephaestus.accounts.signin.webauthn.PasskeyCredentialRepository;
import de.tum.cit.aet.hephaestus.accounts.signin.webauthn.PasskeyJson;
import de.tum.cit.aet.hephaestus.platform.audit.spi.AuditExport;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Objects;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** Reads the fields that belong to Accounts under the export source fence. */
@ConditionalOnServerRole
@Component
public class ExportBundleAssembler {

    /** Auth-event export window. */
    private static final int AUTH_EVENT_WINDOW_MONTHS = 12;

    private final PasskeyCredentialRepository passkeys;
    private final PasskeyJson passkeyJson;
    private final AccountService accountService;
    private final AccountFeatureRepository accountFeatureRepository;
    private final AuditExport audit;
    private final AccountPreferencesQuery preferencesQuery;
    private final GitProviderRegistry gitProviderRegistry;
    private final Clock clock;
    private final AccountDirectoryService directory;
    private final ResearchParticipationQuery researchParticipation;

    public ExportBundleAssembler(
            AccountService accountService,
            AccountFeatureRepository accountFeatureRepository,
            AuditExport audit,
            AccountPreferencesQuery preferencesQuery,
            GitProviderRegistry gitProviderRegistry,
            Clock clock,
            AccountDirectoryService directory,
            ResearchParticipationQuery researchParticipation,
            PasskeyCredentialRepository passkeys,
            PasskeyJson passkeyJson) {
        this.passkeys = passkeys;
        this.passkeyJson = passkeyJson;
        this.accountService = accountService;
        this.accountFeatureRepository = accountFeatureRepository;
        this.audit = audit;
        this.preferencesQuery = preferencesQuery;
        this.gitProviderRegistry = gitProviderRegistry;
        this.clock = clock;
        this.directory = directory;
        this.researchParticipation = researchParticipation;
    }

    @Transactional(readOnly = true)
    public ExportBundle assemble(Long accountId) {
        Account account = accountService.requireById(accountId);
        List<Identity> identities = accountService.activeIdentities(accountId);
        var profiles = gitProviderRegistry.profiles(
                identities.stream().map(ExportBundleAssembler::key).toList());

        ExportBundle.Profile profile = new ExportBundle.Profile(
                Long.toString(Objects.requireNonNull(account.getId())),
                account.getDisplayName(),
                account.getPrimaryEmail(),
                account.getTimeZone(),
                // appRole deliberately not disclosed here — see ExportBundle.Profile (Art.
                // 20(1) scope).
                account.getStatus().name(),
                Objects.requireNonNull(account.getCreatedAt()),
                account.isPasskeyProtectionEnabled());

        List<ExportBundle.Identity> identityViews = identities.stream()
                .map(identity -> toIdentity(identity, profiles.get(key(identity))))
                .toList();

        List<String> featureFlags = accountFeatureRepository.findFlagsByAccountId(accountId);

        boolean practiceFeedbackDelivery = preferencesQuery
                .preferencesForAccount(accountId)
                .map(AccountPreferencesQuery.PreferencesView::practiceFeedbackDeliveryEnabled)
                .orElse(AccountPreferencesQuery.PreferencesView.PRACTICE_FEEDBACK_DELIVERY_ENABLED_BY_DEFAULT);
        ExportBundle.Preferences preferences = new ExportBundle.Preferences(
                researchParticipation.participates(accountId),
                practiceFeedbackDelivery,
                account.isPublicActivityVisible());

        // Real calendar months (not 30-day approximations) so this window matches the partition
        // retention (pg_partman, 12 months), which is also 12 calendar months.
        Instant since = Instant.now(clock)
                .atZone(ZoneOffset.UTC)
                .minusMonths(AUTH_EVENT_WINDOW_MONTHS)
                .toInstant();
        var authEvents = audit.portableEvents(accountId, since);

        return new ExportBundle(
                profile,
                identityViews,
                featureFlags,
                preferences,
                authEvents,
                directory.choice(accountId),
                passkeys.findByAccountId(accountId).stream()
                        .map(p -> {
                            var credential = passkeyJson.readCredential(p.getRecordJson());
                            return new ExportBundle.Passkey(
                                    credential.getLabel(), credential.getCreated(), credential.getLastUsed());
                        })
                        .toList());
    }

    private static GitProviderRegistry.IdentityKey key(Identity identity) {
        return new GitProviderRegistry.IdentityKey(
                identity.getServerId(), identity.getProviderUserKey(), identity.getProviderTeamId());
    }

    private ExportBundle.Identity toIdentity(Identity il, GitProviderRegistry.@Nullable IdentityProfile profile) {
        String provider = gitProviderRegistry.providerTypeName(il.getServerId());
        return new ExportBundle.Identity(
                provider,
                il.getProviderUserKey(),
                profile == null ? null : profile.login(),
                profile == null ? null : profile.displayName(),
                il.getIdentifier(),
                il.getLinkedAt(),
                il.getLastLoginAt());
    }
}
