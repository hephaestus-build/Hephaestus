package de.tum.cit.aet.hephaestus.accounts.signin.oauth;

import de.tum.cit.aet.hephaestus.accounts.account.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.account.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.accounts.account.event.AccountSecurityChangedEvent;
import de.tum.cit.aet.hephaestus.accounts.account.event.RoleChangedEvent;
import de.tum.cit.aet.hephaestus.accounts.account.spi.IdentifierClaim;
import de.tum.cit.aet.hephaestus.accounts.identities.auth.PeopleRegistryService;
import de.tum.cit.aet.hephaestus.accounts.identities.domain.Identity;
import de.tum.cit.aet.hephaestus.accounts.identities.domain.IdentityRepository;
import de.tum.cit.aet.hephaestus.accounts.identities.provider.LoginProvider;
import de.tum.cit.aet.hephaestus.accounts.identities.provider.LoginProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.GitProviderRegistry;
import de.tum.cit.aet.hephaestus.accounts.sessions.auth.AuthProperties;
import de.tum.cit.aet.hephaestus.accounts.signin.auth.VerifiedAccountAbsorption;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.Removals;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationContext;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import java.time.Clock;
import java.time.DateTimeException;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.security.oauth2.core.OAuth2AuthenticationException;
import org.springframework.security.oauth2.core.oidc.user.OidcUser;
import org.springframework.security.oauth2.core.user.OAuth2User;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Resolve accounts by {@link IdentityRepository#findActiveByProviderSubject}; email is contact data, never ownership proof. */
@ConditionalOnServerRole
@Service
@WorkspaceAgnostic("Account provisioning is user-scoped, keyed by (provider, subject)")
public class AccountProvisioningService {
    /** The sign-in refusal code for an account that an instance admin blocked. */
    public static final String ACCOUNT_BLOCKED = "account_blocked";

    /** The refusal code for a stored identity that may belong to an earlier holder of the provider's user ID. */
    public static final String IDENTITY_UNCERTAIN = "identity_uncertain";

    private static final Logger log = LoggerFactory.getLogger(AccountProvisioningService.class);

    private final AccountRepository accountRepository;
    private final IdentityRepository identityRepository;
    private final GitProviderRegistry gitProviderRegistry;
    private final LoginProviderRepository loginProviderRepository;
    private final VerifiedEmailResolver verifiedEmailResolver;
    private final AccountJitCreator accountJitCreator;
    private final AdminBootstrapPolicy adminBootstrapPolicy;
    private final Clock clock;
    private final ApplicationEventPublisher eventPublisher;
    private final Removals removals;
    private final PeopleRegistryService people;
    private final VerifiedAccountAbsorption absorption;
    private final AuthProperties auth;
    private final FirstAdministrator firstAdministrator;

    @PersistenceContext
    private @Nullable EntityManager entityManager;

    public AccountProvisioningService(
            AccountRepository accountRepository,
            IdentityRepository identityRepository,
            GitProviderRegistry gitProviderRegistry,
            LoginProviderRepository loginProviderRepository,
            VerifiedEmailResolver verifiedEmailResolver,
            AccountJitCreator accountJitCreator,
            AdminBootstrapPolicy adminBootstrapPolicy,
            Clock clock,
            ApplicationEventPublisher eventPublisher,
            Removals removals,
            PeopleRegistryService people,
            VerifiedAccountAbsorption absorption,
            AuthProperties auth,
            FirstAdministrator firstAdministrator) {
        this.firstAdministrator = firstAdministrator;
        this.auth = auth;
        this.accountRepository = accountRepository;
        this.identityRepository = identityRepository;
        this.gitProviderRegistry = gitProviderRegistry;
        this.loginProviderRepository = loginProviderRepository;
        this.verifiedEmailResolver = verifiedEmailResolver;
        this.accountJitCreator = accountJitCreator;
        this.adminBootstrapPolicy = adminBootstrapPolicy;
        this.clock = clock;
        this.eventPublisher = eventPublisher;
        this.removals = removals;
        this.people = people;
        this.absorption = absorption;
    }

    /**
     * Outcome of {@link #resolveOrProvision}. {@code identityLinked} is true ONLY when a NEW
     * identity was attached to an existing account (LINK mode) — so the caller can audit
     * IDENTITY_LINKED for a genuine link and LOGIN for a returning login / re-affirm / JIT create.
     * A LINK-mode flow that merely re-affirms an already-linked identity persists no new link, so
     * it reports {@code false}.
     */
    public record ProvisionResult(Account account, @Nullable Long linkedIdentityId) {
        public boolean identityLinked() {
            return linkedIdentityId != null;
        }
    }

    @Transactional
    public ProvisionResult resolveOrProvision(
            String registrationId, String subject, OAuth2User principal, AuthIntentCookie.@Nullable Intent intent) {
        LoginProvider provider = requireLoginProvider(registrationId);
        boolean oidc = provider.getType() == LoginProvider.ProviderType.OIDC;
        // Before any write: the token's issuer keys the identity's namespace, and a registration cached before
        // another server replaced this row could be another type's.
        if (oidc) requireIssuerOf(provider, principal);
        AuthIntentCookie.Intent.Mode mode = (intent != null) ? intent.mode() : AuthIntentCookie.Intent.Mode.LOGIN;
        boolean allowCreation = auth.allowsAccountCreation(provider);
        long serverId = provider.getServerId();
        // Recheck the provider at the callback, even though AuthBeginController checks it at the start.
        if (!IdentitySignIn.allowsIntent(provider.getType().isLinkOnly(), mode == AuthIntentCookie.Intent.Mode.LINK)) {
            throw new LinkOnlyProviderLoginException(registrationId);
        }
        String teamId = oidc || provider.getType().linksDirectly() ? null : teamIdOf(principal);
        if (provider.getType().requiresTeam() && (teamId == null || teamId.isBlank())) {
            throw new IllegalStateException(provider.getType() + " identity is missing team_id");
        }

        var verifiedIdentity = new PersonIdentity(serverId, subject, teamId);
        if (!removals.holdForWrite(List.of(verifiedIdentity))) {
            throw new OAuth2AuthenticationException("identity_processing_suppressed");
        }
        // Before any read of the identity, and held until the transaction ends. No other sign-in, link or member sync
        // can store or claim the identity between what this one reads and what it writes.
        identityRepository.lockOwnership(
                new Long[] {serverId}, new String[] {subject}, new String[] {verifiedIdentity.providerTeamId()});
        if (OrganizationContext.privacyOnly()) {
            // A callback started before suspension must not link, claim a roster account or create a new account.
            if (mode != AuthIntentCookie.Intent.Mode.LOGIN) throw new OAuth2AuthenticationException("no_account");
            if (provider.getType().datesAccountCreation())
                requireSamePerson(verifiedIdentity, accountCreatedAt(principal), null);
            var account = identityRepository
                    .findActiveByProviderSubject(serverId, subject, teamId)
                    .map(Identity::getAccount)
                    .filter(candidate -> candidate.getStatus() == Account.Status.ACTIVE)
                    .orElseThrow(() -> new OAuth2AuthenticationException("no_account"));
            requireActiveAccountForWrite(Objects.requireNonNull(account.getId()));
            return new ProvisionResult(account, null);
        }
        if (provider.getType().linksDirectly()) {
            if (mode != AuthIntentCookie.Intent.Mode.LINK)
                return signInDirectly(provider, verifiedIdentity, allowCreation);
            if (intent == null || intent.linkingAccountId() == null)
                throw new LinkOnlyProviderLoginException(registrationId);
            return linkDirectly(provider, verifiedIdentity, intent.linkingAccountId());
        }

        ProvisionResult result = provision(provider, principal, intent, mode, verifiedIdentity, oidc);
        if (mode == AuthIntentCookie.Intent.Mode.LOGIN) firstAdministrator.claim(serverId, subject, result.account());
        if (oidc && principal instanceof OidcUser oidcUser && result.account().getStatus() == Account.Status.ACTIVE) {
            String claim = provider.getIdentifierClaim();
            Object value =
                    claim == null ? null : oidcUser.getIdToken().getClaims().get(claim);
            identityRepository.updateOidcIdentifier(
                    serverId,
                    subject,
                    Objects.requireNonNull(result.account().getId()),
                    IdentifierClaim.normalize(identifierText(value)).orElse(null));
        }
        return result;
    }

    /** A provider can send a personnel number as a JSON number. Only a whole number has one decimal spelling. */
    private static @Nullable String identifierText(@Nullable Object value) {
        if (value instanceof String text) {
            return text;
        }
        return value instanceof Long || value instanceof Integer ? value.toString() : null;
    }

    /** A disconnected identity can only be restored by an explicit link from its account. */
    private ProvisionResult signInDirectly(LoginProvider provider, PersonIdentity key, boolean allowCreation) {
        var existing = identityRepository.findByExactKey(key.serverId(), key.subject(), key.providerTeamId()).stream()
                .findFirst()
                .orElse(null);
        Account account;
        if (existing == null) {
            if (!allowCreation) throw new OAuth2AuthenticationException("no_account");
            // Not AccountJitCreator: it files the identity in the people registry and claims any unclaimed account
            // that holds it, so a Figma ID could take over recorded activity. Figma data never makes or claims an
            // unclaimed account, so this path saves the account and its identity itself.
            // No roster or contact details. Create the active account and its sign-in identity together.
            account = accountRepository.saveAndFlush(new Account(provider.getDisplayName() + " account"));
            existing = newIdentity(account, key.serverId(), key.subject(), null);
            existing.setLastLoginAt(clock.instant());
            identityRepository.saveAndFlush(existing);
        } else {
            account = existing.getAccount();
            long id = Objects.requireNonNull(account.getId());
            requireActiveAccountForWrite(id);
            if (!identityRepository.isActiveLink(id, key.serverId(), key.subject(), key.providerTeamId()))
                throw new OAuth2AuthenticationException("no_account");
            identityRepository.touchLastLogin(existing.getId(), clock.instant());
        }
        return new ProvisionResult(promoteIfBootstrapAdmin(account, provider, key.subject(), null), null);
    }

    /** Ownership is locked. Serialize competing links on the same account too. */
    private ProvisionResult linkDirectly(LoginProvider provider, PersonIdentity key, long accountId) {
        people.releaseDisconnectedLinks(key, accountId);
        requireActiveAccountForWrite(accountId);
        var existing = identityRepository.findByExactKey(key.serverId(), key.subject(), key.providerTeamId()).stream()
                .findFirst()
                .orElse(null);
        if (existing != null
                && !IdentitySignIn.mayUseLink(
                        Objects.requireNonNull(existing.getAccount().getId()), accountId, false)) {
            throw new AccountLinkConflictException(
                    provider.getRegistrationId(),
                    key.subject(),
                    Objects.requireNonNull(existing.getAccount().getId()));
        }
        var account = accountRepository.findById(accountId).orElseThrow();
        if (existing != null && existing.getDisabledAt() == null) return new ProvisionResult(account, null);
        if (identityRepository.findActiveByAccountId(accountId).stream()
                .anyMatch(row ->
                        provider.getType().name().equals(gitProviderRegistry.providerTypeName(row.getServerId())))) {
            throw new OAuth2AuthenticationException("provider_already_linked");
        }
        var linked = existing == null ? newIdentity(account, key.serverId(), key.subject(), null) : existing;
        linked.setDisabledAt(null);
        linked.setLinkedVia(Identity.LinkedVia.MANUAL);
        linked.setLastLoginAt(clock.instant());
        identityRepository.save(linked);
        publishIdentityLinked(accountId);
        return new ProvisionResult(account, linked.getId());
    }

    private ProvisionResult provision(
            LoginProvider provider,
            OAuth2User principal,
            AuthIntentCookie.@Nullable Intent intent,
            AuthIntentCookie.Intent.Mode mode,
            PersonIdentity verifiedIdentity,
            boolean oidc) {
        String registrationId = provider.getRegistrationId();
        long serverId = verifiedIdentity.serverId();
        String subject = verifiedIdentity.subject();
        String teamId = verifiedIdentity.teamId();
        // A username can change and is not unique (OpenID Connect Core § 5.7), so it grants no bootstrap admin.
        String bootstrapLogin = oidc ? null : loginOf(principal);
        boolean statesCreation = provider.getType().datesAccountCreation();
        Instant accountCreatedAt = statesCreation ? accountCreatedAt(principal) : null;
        @Nullable Long linkingAccountId = null;
        if (mode == AuthIntentCookie.Intent.Mode.LINK) {
            if (intent == null || intent.linkingAccountId() == null) {
                throw new IllegalStateException("auth.link: link mode requires an authenticated account binding");
            }
            linkingAccountId = intent.linkingAccountId();
        }
        if (statesCreation) requireSamePerson(verifiedIdentity, accountCreatedAt, linkingAccountId);
        if (linkingAccountId != null) people.releaseDisconnectedLinks(verifiedIdentity, linkingAccountId);
        Identity link = identityRepository
                .findActiveByProviderSubject(serverId, subject, teamId)
                .orElseGet(() ->
                        identityRepository
                                .findByExactKey(serverId, subject, PersonIdentity.providerTeamId(teamId))
                                .stream()
                                .findFirst()
                                .orElse(null));

        if (link != null) {
            // Only an unclaimed account may give up an active link to a different account.
            Account account = link.getAccount();
            long accountId = Objects.requireNonNull(account.getId());
            boolean absorbed = false;
            boolean reactivated = link.getDisabledAt() != null;
            if (!IdentitySignIn.mayUseLink(
                    accountId, linkingAccountId, account.getStatus() == Account.Status.UNCLAIMED)) {
                throw new AccountLinkConflictException(registrationId, subject, accountId);
            }
            if (linkingAccountId != null && accountId != linkingAccountId) {
                absorption.absorbUnclaimed(new VerifiedAccountClaim(linkingAccountId, accountId, verifiedIdentity));
                // Bulk absorption can detach the identity read before the move.
                accountId = linkingAccountId;
                account = accountRepository.findById(accountId).orElseThrow();
                absorbed = true;
            }
            if ((absorbed || account.getStatus() == Account.Status.UNCLAIMED || reactivated)
                    && people.claim(verifiedIdentity) != accountId) {
                throw new OAuth2AuthenticationException("identity_processing_suppressed");
            }
            requireActiveAccountForWrite(accountId);
            // The account was read before its row was locked, and another sign-in can have changed it since.
            Objects.requireNonNull(entityManager).refresh(account);
            // A restore recovery makes an unclaimed account from an identity alone, without a name.
            if (account.getDisplayName().isBlank()) account.setDisplayName(displayName(principal, subject));
            identityRepository.touchLastLogin(link.getId(), clock.instant());
            if (linkingAccountId == null) saveVerifiedEmail(account, provider.getType(), principal);
            log.info("auth.success: returning login provider={} accountId={}", registrationId, accountId);
            boolean linkedAuthority = absorbed || (linkingAccountId != null && reactivated);
            if (linkedAuthority) publishIdentityLinked(accountId);
            return new ProvisionResult(
                    promoteIfBootstrapAdmin(account, provider, subject, bootstrapLogin),
                    linkedAuthority ? link.getId() : null);
        }

        if (linkingAccountId != null) {
            long sourceId = people.ensureHuman(verifiedIdentity, displayName(principal, subject))
                    .requireAccountId();
            // Before the join, which records the date of the link in the privacy journal.
            storedNotBefore(accountCreatedAt, verifiedIdentity);
            requireActiveAccountForWrite(linkingAccountId);
            if (sourceId != linkingAccountId) {
                absorption.absorbUnclaimed(new VerifiedAccountClaim(linkingAccountId, sourceId, verifiedIdentity));
            }
            people.claim(verifiedIdentity);
            Account account = accountRepository.findById(linkingAccountId).orElseThrow();
            var linked = identityRepository
                    .findActiveByProviderSubject(serverId, subject, teamId)
                    .orElseThrow();
            linked.setLinkedVia(Identity.LinkedVia.MANUAL);
            linked.setLastLoginAt(clock.instant());
            identityRepository.save(linked);
            publishIdentityLinked(linkingAccountId);
            return new ProvisionResult(account, linked.getId());
        }

        Account account = new Account(displayName(principal, subject));
        VerifiedEmailResolver.ResolvedEmail resolvedEmail =
                verifiedEmailResolver.resolve(provider.getType(), principal);
        account.setPrimaryEmail(resolvedEmail.email());
        // nOAuth defence: email is contact-only and is NEVER a lookup key. Stamp the verified timestamp ONLY when the
        // IdP attested verification, as VerifiedEmailResolver decides. Otherwise it stays null = unverified.
        if (resolvedEmail.verified()) {
            account.setPrimaryEmailVerifiedAt(clock.instant());
        }
        Identity newLink = newIdentity(account, serverId, subject, teamId);
        Account created = accountJitCreator.create(account, newLink);
        storedNotBefore(accountCreatedAt, verifiedIdentity);
        log.info(
                "auth.success: resolved accountId={} via provider={} emailVerified={}",
                created.getId(),
                registrationId,
                created.getPrimaryEmailVerifiedAt() != null);
        Account result = promoteIfBootstrapAdmin(created, provider, subject, bootstrapLogin);
        if (result.getAppRole() != Account.AppRole.APP_ADMIN && adminBootstrapPolicy.isConfigured()) {
            log.info(
                    "auth.bootstrap: new accountId={} did not match bootstrap-admins (provider={})",
                    result.getId(),
                    registrationId);
        }
        return new ProvisionResult(result, null);
    }

    /**
     * A member sync creates an account without an address, so the sign-in that finds the account adds it. A verified
     * address also replaces an unverified one, and nothing replaces a verified one. Linking an identity is no source of
     * contact data.
     */
    private void saveVerifiedEmail(Account account, LoginProvider.ProviderType provider, OAuth2User principal) {
        if (account.getPrimaryEmailVerifiedAt() != null) return;
        var resolved = verifiedEmailResolver.resolve(provider, principal);
        String email = resolved.email();
        if (email == null || !resolved.verified()) return;
        accountRepository.lockContactEmail(email);
        // Only one account can have a verified address. The person signs in without it when another account does.
        if (accountRepository.existsByPrimaryEmailIgnoreCaseAndPrimaryEmailVerifiedAtIsNotNull(email)) return;
        account.setPrimaryEmail(email);
        account.setPrimaryEmailVerifiedAt(clock.instant());
        accountRepository.save(account);
    }

    /**
     * The token's issuer must be the row's. The registration that validated the token can be up to a minute old on
     * this replica, while the row, which keys the identity, is read now.
     */
    private static void requireIssuerOf(LoginProvider provider, OAuth2User principal) {
        var issuer = principal instanceof OidcUser oidc ? oidc.getIssuer() : null;
        if (issuer == null || !issuer.toString().equals(provider.getBaseUrl())) {
            throw new OAuth2AuthenticationException("invalid_issuer");
        }
    }

    private void publishIdentityLinked(long accountId) {
        eventPublisher.publishEvent(new AccountSecurityChangedEvent(
                accountId, AccountSecurityChangedEvent.Kind.IDENTITY_LINKED, clock.instant()));
    }

    private void requireActiveAccountForWrite(long accountId) {
        // Native identity locks precede account locks, as they do in person erasure. The scalar
        // locked status cannot be replaced by a potentially stale managed Account entity. A write
        // lock also prevents concurrent bootstrap promotions from upgrading two shared locks.
        String status = accountRepository.lockStatusForUpdate(accountId).orElse("");
        switch (IdentitySignIn.lockedAccount(status)) {
            case ALLOW -> {}
            // The failure handler names this code, so the person learns that an admin blocked the account.
            case BLOCKED -> throw new OAuth2AuthenticationException(ACCOUNT_BLOCKED);
            case SUPPRESSED -> throw new OAuth2AuthenticationException("identity_processing_suppressed");
        }
    }

    private LoginProvider requireLoginProvider(String registrationId) {
        return loginProviderRepository
                .findByRegistrationId(registrationId)
                .orElseThrow(() -> new IllegalArgumentException("unknown login registrationId: " + registrationId));
    }

    // Bootstrap promotion precedes JWT issuance. Demotion requires an explicit admin action.
    private Account promoteIfBootstrapAdmin(
            Account account, LoginProvider provider, String subject, @Nullable String login) {
        String registrationId = provider.getRegistrationId();
        if (provider.isSeededFromEnv()
                && provider.getType().signsIn()
                && account.getAppRole() != Account.AppRole.APP_ADMIN
                && adminBootstrapPolicy.shouldPromote(registrationId, subject, login)) {
            boolean hadAdministrator = accountRepository.lockBootstrapAndCheckAdministratorHistory();
            account.setAppRole(Account.AppRole.APP_ADMIN);
            if (!hadAdministrator) account.setOrganizationAdmin(true);
            accountRepository.save(account);
            if (hadAdministrator)
                eventPublisher.publishEvent(RoleChangedEvent.instanceAdmin(
                        Objects.requireNonNull(account.getId()), false, true, null, clock.instant()));
            log.info(
                    "auth.bootstrap: promoted accountId={} to APP_ADMIN via bootstrap-admins"
                            + " allowlist (provider={})",
                    account.getId(),
                    registrationId);
        }
        return account;
    }

    /**
     * Refuses an identity that can belong to an earlier holder of the provider's user ID. A provider creates an account
     * before Hephaestus stores its identity, so a later creation date names another provider account. Without a date, an
     * identity stays with the account that its person already uses, so that a fault at the provider locks nobody out.
     * Nobody else gets it.
     */
    private void requireSamePerson(
            PersonIdentity identity, @Nullable Instant accountCreatedAt, @Nullable Long linkingAccountId) {
        for (Identity stored :
                identityRepository.findByExactKey(identity.serverId(), identity.subject(), identity.providerTeamId())) {
            if (accountCreatedAt != null) {
                if (!IdentitySignIn.matchesCreationDate(stored.getLinkedAt(), accountCreatedAt))
                    throw uncertain(stored, "the provider account is newer than the stored identity");
                continue;
            }
            Account owner = stored.getAccount();
            if (!IdentitySignIn.withoutCreationDate(owner.getId(), owner.getStatus(), linkingAccountId))
                throw uncertain(stored, "the provider stated no creation date");
            log.warn("auth.claim: not compared, the provider stated no creation date identityId={}", stored.getId());
        }
    }

    private static OAuth2AuthenticationException uncertain(Identity stored, String reason) {
        log.warn("auth.claim: refused, {} identityId={}", reason, stored.getId());
        return new OAuth2AuthenticationException(IDENTITY_UNCERTAIN);
    }

    /** For an identity that this sign-in stored itself: if the provider's clock is ahead, the next sign-in agrees. */
    private void storedNotBefore(@Nullable Instant accountCreatedAt, PersonIdentity identity) {
        if (accountCreatedAt != null)
            identityRepository.raiseLinkedAt(
                    identity.serverId(), identity.subject(), identity.providerTeamId(), accountCreatedAt);
    }

    /** The date that the provider states, or null if it states none that can be read. */
    private static @Nullable Instant accountCreatedAt(OAuth2User principal) {
        String createdAt = stringAttr(principal, "created_at");
        if (createdAt == null) return null;
        try {
            return Instant.parse(createdAt);
        } catch (DateTimeException notADate) {
            return null;
        }
    }

    private static @Nullable String loginOf(OAuth2User principal) {
        return stringAttr(principal, "login", "preferred_username", "username");
    }

    private Identity newIdentity(Account account, long serverId, String subject, @Nullable String teamId) {
        Identity link = new Identity();
        link.setAccount(account);
        link.setServerId(serverId);
        link.setProviderUserKey(subject);
        link.setProviderTeamId(PersonIdentity.providerTeamId(teamId));
        return link;
    }

    private static String displayName(OAuth2User principal, String subject) {
        String name = stringAttr(principal, "name", "display_name", "login", "preferred_username");
        return (name != null && !name.isBlank()) ? name : "user-" + subject;
    }

    // Slack identifies its tenant by a flat claim or nested team.id; Outline uses flattened team_id.
    private static @Nullable String teamIdOf(OAuth2User principal) {
        String flat = stringAttr(principal, "https://slack.com/team_id", "team_id", "tenant_id", "tid");
        if (flat != null) {
            return flat;
        }
        Object team = principal.getAttributes().get("team");
        if (team == null) {
            team = principal.getAttributes().get("https://slack.com/team");
        }
        if (team instanceof Map<?, ?> teamMap && teamMap.get("id") instanceof String id && !id.isBlank()) {
            return id;
        }
        return null;
    }

    private static @Nullable String stringAttr(OAuth2User principal, String... keys) {
        Map<String, Object> attrs = principal.getAttributes();
        for (String k : keys) {
            if (attrs.get(k) instanceof String s && !s.isBlank()) {
                return s;
            }
        }
        return null;
    }
}
