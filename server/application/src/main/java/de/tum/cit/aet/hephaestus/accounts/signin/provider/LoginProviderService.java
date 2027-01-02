package de.tum.cit.aet.hephaestus.accounts.signin.provider;

import de.tum.cit.aet.hephaestus.accounts.account.access.SecurityUtils;
import de.tum.cit.aet.hephaestus.accounts.identities.provider.LoginProvider;
import de.tum.cit.aet.hephaestus.accounts.identities.provider.LoginProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.GitProviderRegistry;
import de.tum.cit.aet.hephaestus.accounts.signin.auth.AuthProperties;
import de.tum.cit.aet.hephaestus.platform.audit.auth.AuthEvent;
import de.tum.cit.aet.hephaestus.platform.audit.auth.AuthEventLogger;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PrivacyJournal;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PrivacyJournalKind;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.security.OutlineOriginPolicy;
import de.tum.cit.aet.hephaestus.platform.security.ScmServerEndpointPolicy;
import de.tum.cit.aet.hephaestus.platform.security.ServerAddress;
import de.tum.cit.aet.hephaestus.platform.security.ServerUrlValidator;
import de.tum.cit.aet.hephaestus.platform.security.SystemSecretOwner;
import de.tum.cit.aet.hephaestus.platform.security.SystemSecrets;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import de.tum.cit.aet.hephaestus.platform.web.errors.InvalidInputException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.ToLongBiFunction;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpStatus;
import org.springframework.modulith.NamedInterface;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.ObjectMapper;

// Only the deployment controls the sign-in method that can grant instance authority.
@NamedInterface("login-providers")
@ConditionalOnServerRole
@Service
@WorkspaceAgnostic("An organization controls its own sign-in methods")
public class LoginProviderService implements SystemSecretOwner {

    static final String GITHUB_SCOPES = "read:user user:email";
    // GitLab is plain OAuth2, NOT OIDC — scope must NOT contain "openid" (see
    // sanitizeScopesOrThrow).
    // "read_user" alone returns id + username + email from /api/v4/user. See ADR 0017.
    static final String GITLAB_SCOPES = "read_user";
    // "Sign in with Slack" is OIDC: the id_token carries the sub + verified team_id claim, and
    // "openid" is REQUIRED (it makes Spring take the OIDC path).
    static final String SLACK_SCOPES = "openid profile email";
    // Outline is plain OAuth2, NOT OIDC — scope must NOT contain "openid" (see
    // sanitizeScopesOrThrow).
    // "read" is Outline's read-everything scope, sufficient for the POST /api/auth.info identity
    // probe.
    static final String OUTLINE_SCOPES = "read";
    // OIDC requires "openid": it selects Spring's OIDC path, which validates the ID token.
    static final String OIDC_SCOPES = "openid profile email";
    private static final String GITHUB_COM = "https://github.com";
    private static final String SLACK_COM = "https://slack.com";

    private static final Logger log = LoggerFactory.getLogger(LoginProviderService.class);

    private final LoginProviderRepository repository;
    private final GitProviderRegistry servers;
    private final SignInProviders signInProviders;
    private final LoginProviderClientRegistrationRepository registrationCache;
    private final AuthProperties authProperties;
    private final AuthEventLogger authEventLogger;
    private final ObjectMapper objectMapper;
    private final OutlineOriginPolicy outlineOriginPolicy;
    private final ScmServerEndpointPolicy scmEndpoints;
    private final SystemSecrets secrets;
    private final OidcDiscovery oidcDiscovery;
    private final TransactionTemplate transactions;
    private final PrivacyJournal journal;

    public LoginProviderService(
            LoginProviderRepository repository,
            GitProviderRegistry servers,
            SignInProviders signInProviders,
            LoginProviderClientRegistrationRepository registrationCache,
            AuthProperties authProperties,
            AuthEventLogger authEventLogger,
            ObjectMapper objectMapper,
            OutlineOriginPolicy outlineOriginPolicy,
            ScmServerEndpointPolicy scmEndpoints,
            SystemSecrets secrets,
            OidcDiscovery oidcDiscovery,
            PlatformTransactionManager transactionManager,
            PrivacyJournal journal) {
        this.journal = journal;
        this.repository = repository;
        this.servers = servers;
        this.signInProviders = signInProviders;
        this.oidcDiscovery = oidcDiscovery;
        this.transactions = new TransactionTemplate(transactionManager);
        this.secrets = secrets;
        this.registrationCache = registrationCache;
        this.authProperties = authProperties;
        this.authEventLogger = authEventLogger;
        this.objectMapper = objectMapper;
        this.outlineOriginPolicy = outlineOriginPolicy;
        this.scmEndpoints = scmEndpoints;
    }

    /** Enabled providers for the login page / discovery, stable order. */
    @Transactional(readOnly = true)
    public List<LoginProvider> listEnabled() {
        return repository.findByEnabledTrueOrderByDisplayNameAsc().stream()
                .filter(registrationCache::isApproved)
                .toList();
    }

    /** All providers (incl. disabled) for the admin UI, stable order. */
    @Transactional(readOnly = true)
    public List<LoginProvider> listAll() {
        return repository.findAll(Sort.by("displayName").ascending());
    }

    /**
     * The enabled provider behind a registration id, or empty when unknown/disabled — the
     * login-begin lookup ({@code AuthBeginController}): an unknown or disabled provider must not
     * start an OAuth flow, and the row's type drives the link-only gate. No transaction: an OIDC
     * registration can read its issuer.
     */
    public Optional<LoginProvider> findEnabled(String registrationId) {
        // An OIDC issuer that cannot be read now starts no flow: Spring would answer a missing registration with a 500.
        return repository
                .findByRegistrationId(registrationId)
                .filter(LoginProvider::isEnabled)
                .filter(registrationCache::isApproved)
                .filter(provider -> provider.getType() != LoginProvider.ProviderType.OIDC
                        || registrationCache.findByRegistrationId(registrationId) != null);
    }

    @Transactional(readOnly = true)
    public LoginProvider require(String registrationId) {
        return loadRequired(registrationId);
    }

    private LoginProvider loadRequired(String registrationId) {
        return repository
                .findByRegistrationId(registrationId)
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.NOT_FOUND, "The login provider was not found: " + registrationId));
    }

    /**
     * Create a new login provider (instance admin). The client secret is sealed at rest. An OIDC issuer's
     * discovery document is read first, with no transaction open.
     */
    public LoginProvider create(Draft draft) {
        String identifierClaim = prepare(draft);
        return Objects.requireNonNull(transactions.execute(status -> {
            LoginProvider saved = insert(draft, identifierClaim, servers::resolveServerId);
            audit(AuthEvent.EventType.LOGIN_PROVIDER_CREATED, saved, null);
            return saved;
        }));
    }

    /** Discovery can make an external request. Complete it before the directory lock is taken. */
    public FirstSignIn prepareFirstSignIn(Draft draft) {
        String claim = prepare(draft);
        if (!draft.type().signsIn())
            throw new ResponseStatusException(
                    HttpStatus.UNPROCESSABLE_CONTENT, "Choose a provider that supports sign-in.");
        return register -> insert(draft, claim, register).getServerId();
    }

    @NamedInterface("login-providers")
    @FunctionalInterface
    public interface FirstSignIn {
        /** Stores the login provider and gives the id of its server. */
        long install(ToLongBiFunction<String, String> register);
    }

    private @Nullable String prepare(Draft draft) {
        if (draft.type().operatorPinned() || registrationCache.isPinnedSlot(blankToNull(draft.registrationId())))
            throw new ResponseStatusException(
                    HttpStatus.UNPROCESSABLE_CONTENT, "The instance operator configures this app.");
        String identifierClaim = validateIdentifierClaim(draft.type(), draft.identifierClaim());
        if (draft.type() == LoginProvider.ProviderType.OIDC) {
            OidcDiscovery.Result discovered = oidcDiscovery.refresh(resolveBaseUrl(draft.type(), draft.baseUrl()));
            if (discovered.endpoints() == null) {
                throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_CONTENT, discovered.reason());
            }
        }
        return identifierClaim;
    }

    private LoginProvider insert(
            Draft draft, @Nullable String identifierClaim, ToLongBiFunction<String, String> register) {
        String registrationId =
                draft.registrationId() == null ? "" : draft.registrationId().trim();
        if (!registrationId.matches("^[a-z][a-z0-9-]{1,62}$")) {
            throw new ResponseStatusException(
                    HttpStatus.UNPROCESSABLE_CONTENT,
                    "Enter a registration ID of 2 to 63 characters. Start with a lowercase letter,"
                            + " then use only lowercase letters, digits, or hyphens.");
        }
        if (repository.existsByRegistrationId(registrationId)) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT, "The login provider “" + registrationId + "” already exists.");
        }
        LoginProvider provider = new LoginProvider();
        provider.setRegistrationId(registrationId);
        provider.setType(draft.type());
        String displayName = blankToNull(draft.displayName());
        provider.setDisplayName(displayName == null ? registrationId : displayName);
        provider.setBaseUrl(resolveBaseUrl(draft.type(), draft.baseUrl()));
        provider.setServerId(register.applyAsLong(provider.getType().name(), provider.getBaseUrl()));
        provider.setClientId(requireValue(draft.clientId(), "clientId"));
        provider.replaceClientSecret(requireValue(draft.clientSecret(), "clientSecret"), secrets);
        provider.setScopes(resolveScopes(draft.type(), draft.scopes()));
        provider.setIdentifierClaim(identifierClaim);
        provider.setEnabled(true);
        provider.setSeededFromEnv(false);
        return persist(provider);
    }

    /**
     * Apply a partial update (only non-null fields). registrationId + type are immutable identity.
     */
    @Transactional
    public LoginProvider update(String registrationId, Patch patch) {
        repository.acquireProvidersLock();
        LoginProvider provider = repository
                .findByRegistrationIdForUpdate(registrationId)
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.NOT_FOUND, "The login provider was not found: " + registrationId));
        if (provider.isSeededFromEnv() && provider.getType().signsIn())
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "The installation controls this sign-in method.");
        if (provider.getApp().getType() != null
                && (patch.clientId() != null || patch.clientSecret() != null || patch.scopes() != null)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Only the instance admin can change this app.");
        }
        if (provider.getType().operatorPinned()
                && (patch.baseUrl() != null
                        || patch.scopes() != null
                        || (Boolean.TRUE.equals(patch.enabled()) && !registrationCache.isApproved(provider))))
            throw new ResponseStatusException(
                    HttpStatus.UNPROCESSABLE_CONTENT, "This app has a fixed address and scopes.");
        // A provider address identifies the accounts that signed in through it. Older forms echo the saved address.
        if (patch.baseUrl() != null
                && !patch.baseUrl().isBlank()
                && (provider.getType() == LoginProvider.ProviderType.OIDC
                        || !ServerAddress.same(provider.getBaseUrl(), patch.baseUrl()))) {
            throw new ResponseStatusException(
                    HttpStatus.UNPROCESSABLE_CONTENT,
                    "You cannot change the address of a saved login provider. Add a provider for the new address.");
        }
        // Field NAMES only — this list goes into the audit trail, so it must stay free of values.
        List<String> changed = new ArrayList<>();
        if (patch.displayName() != null && !patch.displayName().isBlank()) {
            provider.setDisplayName(patch.displayName().trim());
            changed.add("displayName");
        }
        if (patch.clientId() != null && !patch.clientId().isBlank()) {
            provider.setClientId(patch.clientId().trim());
            changed.add("clientId");
        }
        // Write-only secret: a null/blank value leaves the sealed secret unchanged.
        if (patch.clientSecret() != null && !patch.clientSecret().isBlank()) {
            provider.replaceClientSecret(patch.clientSecret(), secrets);
            changed.add("clientSecret");
        }
        if (patch.scopes() != null && !patch.scopes().isBlank()) {
            provider.setScopes(sanitizeScopesOrThrow(provider.getType(), patch.scopes()));
            changed.add("scopes");
        }
        if (patch.identifierClaim() != null) {
            String claim = validateIdentifierClaim(provider.getType(), patch.identifierClaim());
            if (!Objects.equals(claim, provider.getIdentifierClaim())) {
                provider.setIdentifierClaim(claim);
                changed.add("identifierClaim");
                // A stored value came from the old claim and must not answer for the new one. The row lock and the
                // version check keep an in-flight sign-in out.
                signInProviders.clearIdentifiers(provider);
            }
        }
        if (patch.enabled() != null && !patch.enabled() && provider.isEnabled()) {
            requireNotLastEnabled(registrationId, "disable");
            provider.setEnabled(false);
            changed.add("enabled");
        } else if (patch.enabled() != null && patch.enabled()) {
            provider.setEnabled(true);
            changed.add("enabled");
        }
        LoginProvider saved = persist(provider);
        audit(AuthEvent.EventType.LOGIN_PROVIDER_UPDATED, saved, changed);
        log.info("auth.login-provider: admin updated '{}' (enabled={})", registrationId, saved.isEnabled());
        return saved;
    }

    /**
     * Delete a login provider. Refuses to remove the last enabled one (would lock everyone out). The journal fact lets a
     * recovery close the provider again ({@link #turnOffAgain}).
     */
    @Transactional
    public void delete(String registrationId) {
        repository.acquireProvidersLock();
        LoginProvider provider = repository
                .findByRegistrationIdForUpdate(registrationId)
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.NOT_FOUND, "The login provider was not found: " + registrationId));
        if (provider.isSeededFromEnv() && provider.getType().signsIn())
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "The installation controls this sign-in method.");
        if (provider.isEnabled()) {
            requireNotLastEnabled(registrationId, "delete");
        }
        // The issuer's identities survive the deletion. A new registration must capture its own identifiers.
        signInProviders.clearIdentifiers(provider);
        repository.delete(provider);
        journal.record(
                PrivacyJournalKind.LOGIN_PROVIDER_DELETED,
                Map.of("loginProviderId", Objects.requireNonNull(provider.getId())));
        registrationCache.evict(registrationId);
        audit(AuthEvent.EventType.LOGIN_PROVIDER_DELETED, provider, null);
        log.info("auth.login-provider: admin deleted '{}'", registrationId);
    }

    /**
     * Turns off a provider that a restore brought back after its deletion. Unlike an admin's change, it also turns off the
     * last provider that signs somebody in: the deletion closed that access. An admin can turn the provider on again.
     *
     * @return the accounts with a link to the provider that no provider signs in any more
     */
    @Transactional
    public List<Long> turnOffAgain(long id) {
        LoginProvider provider = repository.findById(id).orElse(null);
        if (provider == null) return List.of();
        provider.setEnabled(false);
        persist(provider);
        signInProviders.clearIdentifiers(provider);
        return signInProviders.accountsSignedInOnlyThrough(provider);
    }

    @Transactional(readOnly = true)
    public boolean canSignSomeoneIn() {
        return !signInProviders.list().isEmpty();
    }

    // Audit changed field names only; provider values can contain credentials.
    private void audit(AuthEvent.EventType type, LoginProvider provider, @Nullable List<String> changed) {
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("registrationId", provider.getRegistrationId());
        details.put("type", provider.getType().name());
        details.put("enabled", provider.isEnabled());
        if (changed != null) {
            details.put("changed", changed);
        }
        authEventLogger
                .event(type, AuthEvent.Result.SUCCESS)
                .actingAccount(SecurityUtils.getCurrentAccountId().orElse(null))
                .details(objectMapper.writeValueAsString(details))
                .record();
    }

    @Transactional
    public void seedFromEnvOnStartup() {
        // Sorted by registration id for deterministic seeding when two entries collide on (type,
        // baseUrl).
        record Instance(LoginProvider.ProviderType type, ServerAddress server) {}
        Set<Instance> seededInstances = new HashSet<>();
        long methods = authProperties.loginProviders().entrySet().stream()
                .filter(entry -> entry.getValue() != null
                        && entry.getValue().configured()
                        && entry.getValue().type().signsIn()
                        && entry.getValue().type().operatorPinned() == registrationCache.isPinnedSlot(entry.getKey()))
                .count();
        if (methods > 1)
            throw new IllegalStateException(
                    "Configure one sign-in method for the installation. Add the others in the organization.");
        new TreeMap<>(authProperties.loginProviders()).forEach((registrationId, seed) -> {
            if (seed == null) {
                return;
            }
            String id = registrationId == null ? "" : registrationId.trim();
            if (seed.partiallyConfigured()) {
                // Half a credential: seeding it would offer an ENABLED provider
                // whose every OAuth exchange
                // 401s at the IdP with an opaque error. Skip it — and say exactly
                // which env var is missing.
                log.error(
                        "auth.login-provider: NOT seeding '{}' — it is"
                                + " half-configured: {} is blank. Set {}, or clear the"
                                + " other half to disable this provider entirely.",
                        id,
                        seed.missingCredentialField(),
                        envKnobFor(id, seed.missingCredentialField()));
                return;
            }
            if (!seed.configured()) {
                return;
            }
            if (seed.type().operatorPinned() != registrationCache.isPinnedSlot(id)) {
                log.error("auth.login-provider: registration id and operator app type do not match for {}", id);
                return;
            }
            if (!id.matches("^[a-z][a-z0-9-]{1,62}$")) {
                log.error(
                        "auth.login-provider: NOT seeding '{}' — invalid"
                                + " registration id. It must be 2-63 chars: a lowercase"
                                + " letter followed by lowercase letters, digits, or"
                                + " hyphens (e.g. 'gitlab-lrz').",
                        registrationId);
                return;
            }
            repository.acquireProvidersLock();
            if (repository.existsByRegistrationId(id)) {
                return; // seed-once (see class javadoc)
            }
            String baseUrl;
            try {
                baseUrl = resolveBaseUrl(seed.type(), seed.baseUrl());
            } catch (ResponseStatusException e) {
                // The common self-hosted-Outline / self-hosted-GitLab trip-wire:
                // credentials set, base URL
                // blank, http://, or a private/internal address (rejected by the
                // SSRF guard).
                log.error(
                        "auth.login-provider: NOT seeding '{}' ({}) — its base URL"
                                + " is unusable: {}. Set {} to the instance's public"
                                + " HTTPS origin (e.g. https://wiki.example.com).",
                        id,
                        seed.type(),
                        e.getReason(),
                        envKnobFor(id, "base-url"));
                return;
            }
            // One login app per SCM instance (uq on type+base_url): skip a
            // duplicate so a misconfiguration
            // can't crash startup on a constraint violation.
            var address = ServerAddress.forProvider(seed.type().name(), baseUrl);
            if (!seededInstances.add(new Instance(seed.type(), address))
                    || repository.existsByTypeAndBaseUrl(seed.type(), address)) {
                log.warn(
                        "auth.login-provider: skipping seed '{}' — a {} provider" + " for {} already exists",
                        id,
                        seed.type(),
                        baseUrl);
                return;
            }
            String displayName =
                    seed.displayName().isBlank() ? id : seed.displayName().trim();
            seed(
                    id,
                    seed.type(),
                    displayName,
                    baseUrl,
                    seed.clientId().trim(),
                    seed.clientSecret(),
                    resolveScopes(seed.type(), null));
            log.info("auth.login-provider: seeded '{}' ({} {}) from env", id, seed.type(), baseUrl);
        });
    }

    // Keep shipped environment names aligned with application.yml for operator diagnostics.
    private static final Map<String, String> SHIPPED_SLOT_ENV_PREFIX = Map.of(
            "github",
            "GITHUB_OAUTH",
            "gitlab",
            "GITLAB_OAUTH",
            "slack",
            "SLACK_OAUTH",
            "outline",
            "OUTLINE_OAUTH",
            "figma",
            "FIGMA_OAUTH");

    private static String envKnobFor(String registrationId, String field) {
        String prefix = SHIPPED_SLOT_ENV_PREFIX.get(registrationId);
        if (prefix == null) {
            return "hephaestus.auth.login-providers." + registrationId + "." + field;
        }
        return prefix + "_" + field.toUpperCase(Locale.ROOT).replace('-', '_');
    }

    private void seed(
            String registrationId,
            LoginProvider.ProviderType type,
            String displayName,
            String baseUrl,
            String clientId,
            String clientSecret,
            String scopes) {
        LoginProvider provider = new LoginProvider();
        provider.setRegistrationId(registrationId);
        provider.setType(type);
        provider.setDisplayName(displayName);
        provider.setBaseUrl(baseUrl);
        provider.setServerId(servers.resolveServerId(provider.getType().name(), provider.getBaseUrl()));
        provider.setClientId(clientId);
        provider.replaceClientSecret(clientSecret, secrets);
        provider.setScopes(scopes);
        provider.setEnabled(true);
        provider.setSeededFromEnv(true);
        repository.save(provider);
    }

    private LoginProvider persist(LoginProvider provider) {
        // Flush here rather than at commit: an update mutates a managed entity, so a UNIQUE(type,
        // base_url) violation would otherwise surface after the caller has already recorded a
        // SUCCESS.
        // That row is written in its own REQUIRES_NEW transaction, so it outlives the rollback and
        // the
        // trail keeps a change that never happened.
        LoginProvider saved = repository.saveAndFlush(provider);
        registrationCache.evict(saved.getRegistrationId());
        return saved;
    }

    private String resolveBaseUrl(LoginProvider.ProviderType type, @Nullable String baseUrl) {
        // The operator app origin was validated at startup. No admin request may supply it.
        if (type.operatorPinned())
            return ServerAddress.of(Objects.requireNonNull(baseUrl)).value();
        if (type == LoginProvider.ProviderType.GITHUB && (baseUrl == null || baseUrl.isBlank())) {
            return GITHUB_COM;
        }
        if (type == LoginProvider.ProviderType.OIDC) {
            String issuer = baseUrl == null ? "" : baseUrl.trim();
            try {
                oidcDiscovery.validateIssuer(issuer);
            } catch (InvalidInputException e) {
                throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_CONTENT, e.getMessage(), e);
            }
            return issuer;
        }
        if (type == LoginProvider.ProviderType.SLACK) {
            // Slack login is slack.com only (the registration builder hardcodes the slack.com OIDC
            // endpoints).
            return SLACK_COM;
        }
        String value = baseUrl == null ? "" : baseUrl.trim();
        try {
            if (type == LoginProvider.ProviderType.GITLAB || type == LoginProvider.ProviderType.GITHUB)
                scmEndpoints.validate(value);
            else ServerUrlValidator.validate(value);
            value = ServerAddress.of(value).value();
        } catch (InvalidInputException e) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_CONTENT, e.getMessage(), e);
        } catch (IllegalArgumentException e) {
            throw new ResponseStatusException(
                    HttpStatus.UNPROCESSABLE_CONTENT, "This base URL is not valid. Check it and try again.", e);
        }
        if (type == LoginProvider.ProviderType.OUTLINE && !outlineOriginPolicy.allows(value)) {
            throw new ResponseStatusException(
                    HttpStatus.UNPROCESSABLE_CONTENT,
                    "This Outline address is not approved on this instance. Ask your instance"
                            + " operator to approve it.");
        }
        return value;
    }

    private String resolveScopes(LoginProvider.ProviderType type, @Nullable String scopes) {
        if (scopes != null && !scopes.isBlank()) {
            return sanitizeScopesOrThrow(type, scopes);
        }
        return switch (type) {
            case GITHUB -> GITHUB_SCOPES;
            case GITLAB -> GITLAB_SCOPES;
            case SLACK -> SLACK_SCOPES;
            case OUTLINE -> OUTLINE_SCOPES;
            case OIDC -> OIDC_SCOPES;
            case FIGMA -> registrationCache.pinnedScopes();
        };
    }

    // openid selects Spring's OIDC path; GitLab and Outline registrations require plain OAuth2.
    private static String sanitizeScopesOrThrow(LoginProvider.ProviderType type, String scopes) {
        String trimmed = scopes.trim();
        // Without it Spring takes the plain OAuth2 path, which validates no ID token.
        if (type == LoginProvider.ProviderType.OIDC
                && !List.of(trimmed.split("\\s+")).contains("openid")) {
            throw new ResponseStatusException(
                    HttpStatus.UNPROCESSABLE_CONTENT, "An OpenID Connect provider needs the scope “openid”.");
        }
        if (type == LoginProvider.ProviderType.GITLAB || type == LoginProvider.ProviderType.OUTLINE) {
            String replacement = type == LoginProvider.ProviderType.GITLAB ? "“read_user”" : "“read”";
            for (String scope : trimmed.split("\\s+", -1)) {
                if (scope.equalsIgnoreCase("openid")) {
                    throw new ResponseStatusException(
                            HttpStatus.UNPROCESSABLE_CONTENT,
                            type
                                    + " login uses the plain OAuth2 flow. The scope must not"
                                    + " contain “openid”. Use "
                                    + replacement
                                    + " instead.");
                }
            }
        }
        return trimmed;
    }

    private void requireNotLastEnabled(String registrationId, String verb) {
        List<LoginProvider> enabled = signInProviders.list();
        boolean isLast = enabled.stream().allMatch(p -> p.getRegistrationId().equals(registrationId));
        if (!enabled.isEmpty() && isLast) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "You cannot " + verb + " the last enabled login provider. Without it, no one can sign in.");
        }
    }

    private static @Nullable String blankToNull(@Nullable String value) {
        return (value == null || value.isBlank()) ? null : value;
    }

    private static String requireValue(@Nullable String value, String field) {
        if (value == null || value.isBlank()) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_CONTENT, field + " is required.");
        }
        return value.trim();
    }

    /**
     * Claims that never name a team placement (J5): the subject is the account key and never crosses clients, email is
     * never a key, the registered ID token claims describe the token, not the person, and people can often edit the
     * profile claims of OpenID Connect Core § 5.1 at the provider. {@code preferred_username} stays allowed, because
     * some providers carry the identifier there and own it.
     */
    private static final Set<String> RESERVED_IDENTIFIER_CLAIMS = Set.of(
            "sub",
            "email",
            "email_verified",
            "iss",
            "aud",
            "exp",
            "nbf",
            "iat",
            "jti",
            "sid",
            "auth_time",
            "nonce",
            "acr",
            "amr",
            "azp",
            "at_hash",
            "c_hash",
            "name",
            "given_name",
            "family_name",
            "middle_name",
            "nickname",
            "profile",
            "picture",
            "website",
            "gender",
            "birthdate",
            "zoneinfo",
            "locale",
            "phone_number",
            "phone_number_verified",
            "address",
            "updated_at");

    private static @Nullable String validateIdentifierClaim(LoginProvider.ProviderType type, @Nullable String claim) {
        if (claim == null) {
            return null;
        }
        if (type != LoginProvider.ProviderType.OIDC) {
            throw new ResponseStatusException(
                    HttpStatus.UNPROCESSABLE_CONTENT, "The identifier claim applies only to OpenID Connect providers.");
        }
        if (claim.isEmpty()) {
            return null;
        }
        if (!claim.matches("[A-Za-z0-9_.:-]{1,64}")) {
            throw new ResponseStatusException(
                    HttpStatus.UNPROCESSABLE_CONTENT,
                    "Enter 1 to 64 letters, digits, underscores, periods, colons, or hyphens for the identifier claim.");
        }
        if (RESERVED_IDENTIFIER_CLAIMS.contains(claim)) {
            throw new ResponseStatusException(
                    HttpStatus.UNPROCESSABLE_CONTENT,
                    "Choose a claim that only this provider can set, such as uid. The subject, the email, the profile"
                            + " claims and the token's own claims cannot identify a team placement.");
        }
        return claim;
    }

    /** Create command (instance admin). {@code scopes} may be null → defaulted by {@code type}. */
    @NamedInterface("login-providers")
    public record Draft(
            String registrationId,
            LoginProvider.ProviderType type,
            @Nullable String displayName,
            @Nullable String baseUrl,
            String clientId,
            String clientSecret,
            @Nullable String scopes,
            @Nullable String identifierClaim) {
        @Override
        public String toString() {
            return "Draft[registrationId=" + registrationId + ", type=" + type + ", displayName=" + displayName
                    + ", baseUrl=" + baseUrl + ", clientId=" + clientId + ", clientSecret=***, scopes=" + scopes
                    + ", identifierClaim=" + identifierClaim + "]";
        }
    }

    /** Partial-update command; every field null = leave unchanged. */
    public record Patch(
            @Nullable String displayName,
            @Nullable String baseUrl,
            @Nullable String clientId,
            @Nullable String clientSecret,
            @Nullable String scopes,
            @Nullable Boolean enabled,
            @Nullable String identifierClaim) {
        @Override
        public String toString() {
            return "Patch[displayName=" + displayName + ", baseUrl=" + baseUrl + ", clientId=" + clientId
                    + ", clientSecret=***, scopes=" + scopes + ", enabled=" + enabled + ", identifierClaim="
                    + identifierClaim + "]";
        }
    }

    @Override
    @Transactional
    public int resealWithActiveKey(SystemSecrets secrets) {
        int resealed = 0;
        for (var row : repository.lockAppsForKeyRotation()) {
            if (row.resealWithActiveKey(secrets)) resealed++;
        }
        return resealed;
    }
}
