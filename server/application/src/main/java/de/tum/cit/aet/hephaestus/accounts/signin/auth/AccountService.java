package de.tum.cit.aet.hephaestus.accounts.signin.auth;

import de.tum.cit.aet.hephaestus.accounts.account.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.account.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.accounts.account.event.AccountDeletionRequestedEvent;
import de.tum.cit.aet.hephaestus.accounts.account.event.AccountSecurityChangedEvent;
import de.tum.cit.aet.hephaestus.accounts.account.event.RoleChangedEvent;
import de.tum.cit.aet.hephaestus.accounts.identities.LinkedIntegrationRows;
import de.tum.cit.aet.hephaestus.accounts.identities.domain.Identity;
import de.tum.cit.aet.hephaestus.accounts.identities.domain.IdentityRepository;
import de.tum.cit.aet.hephaestus.accounts.identities.provider.LoginProvider;
import de.tum.cit.aet.hephaestus.accounts.identities.provider.LoginProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.GitProviderRegistry;
import de.tum.cit.aet.hephaestus.accounts.sessions.auth.SessionRevocation;
import de.tum.cit.aet.hephaestus.accounts.sessions.jwt.IssuedJwt;
import de.tum.cit.aet.hephaestus.accounts.sessions.jwt.IssuedJwtRepository;
import de.tum.cit.aet.hephaestus.accounts.signin.oauth.AuthIntentCookie;
import de.tum.cit.aet.hephaestus.accounts.signin.provider.SignInProviders;
import de.tum.cit.aet.hephaestus.platform.audit.auth.AuthEvent;
import de.tum.cit.aet.hephaestus.platform.audit.auth.AuthEventLogger;
import de.tum.cit.aet.hephaestus.platform.privacy.AccountDeletion;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PrivacyJournal;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PrivacyJournalKind;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.time.Clock;
import java.time.Instant;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@ConditionalOnServerRole
@Service
@WorkspaceAgnostic("Account operations are user/system-scoped, not workspace-scoped")
public class AccountService implements AccountDeletion {

    private final AccountRepository accountRepository;
    private final IdentityRepository identityRepository;
    private final LinkedIntegrationRows linkedRows;
    private final SessionRevocation sessionRevocation;
    private final AuthEventLogger authEventLogger;
    private final ApplicationEventPublisher eventPublisher;
    private final Clock clock;
    private final GitProviderRegistry providers;
    private final LoginProviderRepository loginProviders;
    private final SignInProviders signInProviders;

    private final PrivacyJournal journal;
    private final AuthIntentCookie authIntentCookie;
    private final IssuedJwtRepository issuedTokens;

    public AccountService(
            AccountRepository accountRepository,
            IdentityRepository identityRepository,
            LinkedIntegrationRows linkedRows,
            SessionRevocation sessionRevocation,
            AuthEventLogger authEventLogger,
            ApplicationEventPublisher eventPublisher,
            Clock clock,
            GitProviderRegistry providers,
            PrivacyJournal journal,
            LoginProviderRepository loginProviders,
            SignInProviders signInProviders,
            AuthIntentCookie authIntentCookie,
            IssuedJwtRepository issuedTokens) {
        this.authIntentCookie = authIntentCookie;
        this.issuedTokens = issuedTokens;
        this.journal = journal;
        this.loginProviders = loginProviders;
        this.signInProviders = signInProviders;
        this.accountRepository = accountRepository;
        this.identityRepository = identityRepository;
        this.linkedRows = linkedRows;
        this.sessionRevocation = sessionRevocation;
        this.authEventLogger = authEventLogger;
        this.eventPublisher = eventPublisher;
        this.clock = clock;
        this.providers = providers;
    }

    public AuthIntentCookie.@Nullable Confirmation takeLinkConfirmation(
            HttpServletRequest request, HttpServletResponse response, long accountId) {
        return authIntentCookie.takeConfirmation(request, response, accountId);
    }

    public Account requireById(Long id) {
        return accountRepository.findById(id).orElseThrow(AccountService::accountNotFound);
    }

    private static ResponseStatusException accountNotFound() {
        return new ResponseStatusException(HttpStatus.NOT_FOUND, "The account was not found.");
    }

    /** A sign-in issuer names a provider. The opaque subject cannot name a person. */
    @Transactional(readOnly = true)
    public Map<Long, String> oidcProviderNames(List<Long> serverIds) {
        if (serverIds.isEmpty()) return Map.of();
        return loginProviders.findByTypeAndServerIdIn(LoginProvider.ProviderType.OIDC, serverIds).stream()
                .collect(Collectors.toMap(LoginProvider::getServerId, LoginProvider::getDisplayName));
    }

    @Transactional(readOnly = true)
    public List<Identity> activeIdentities(Long accountId) {
        return identityRepository.findActiveByAccountId(accountId);
    }

    /**
     * GDPR Art. 17 deletion of the person's own account: status {@code DELETING}, {@code deleted_at}, and every
     * session revoked, in one step. Once this commits, {@link AccountHardDeleteSweeper} purges the account at once,
     * and its hourly sweep retries a purge that did not finish. There is no undo window: the person confirmed with a
     * recent sign-in, and nothing remains to stop. Retained, lawful-basis audit data (auth_event, Art. 30) and the
     * read-only git-activity mirror (Art. 17(3)) are intentionally kept.
     */
    @Override
    @Transactional
    public void softDelete(Long accountId) {
        // Lock before reading, so the status change and the revocation are one step to every
        // issuance.
        sessionRevocation.lockAccount(accountId);
        Account account = requireById(accountId);
        if (account.getStatus() == Account.Status.DELETING || account.getStatus() == Account.Status.DELETED) {
            // Idempotent: only ACTIVE/BLOCKED → DELETING records ACCOUNT_DELETED and asks for the purge once.
            return;
        }
        requireRemovable(account);
        account.startDeletion(clock.instant());
        accountRepository.save(account);
        sessionRevocation.revokeAccount(accountId, IssuedJwt.RevokedReason.ACCOUNT_DELETED, null, null);
        authEventLogger
                .event(AuthEvent.EventType.ACCOUNT_DELETED, AuthEvent.Result.SUCCESS)
                .account(accountId)
                .record();
        journal.record(PrivacyJournalKind.ACCOUNT_ERASED, Map.of("accountId", accountId));
        // Same transaction as the status flip: the purge runs only once the deletion committed.
        eventPublisher.publishEvent(new AccountDeletionRequestedEvent(accountId));
    }

    /**
     * Marks the account for an administrator's erasure. The erasure request records the deletion, so this writes no
     * auth event, journal entry or deletion event. The deletion time is the database time of the caller's transaction.
     */
    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void startErasure(long accountId) {
        requireRemovable(requireById(accountId));
        accountRepository.startErasure(accountId);
        revokeForErasure(accountId);
    }

    /** Marks the account once for an erasure that a direct purge or a restore admitted. It writes no event either. */
    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void startErasureOnce(long accountId) {
        if (accountRepository.startErasureOnce(accountId) != 0) revokeForErasure(accountId);
    }

    private void revokeForErasure(long accountId) {
        issuedTokens.revokeAllForAccount(accountId, Instant.now(), IssuedJwt.RevokedReason.ACCOUNT_DELETED);
    }

    /**
     * Unlink (remove) a federated identity from the current account. Two safety rules, both
     * standard for account-linking UIs:
     *
     * <ul>
     *   <li><b>Ownership</b> — only a link the account actually owns can be removed (404
     *       otherwise), so one user can never detach another's identity.
     *   <li><b>Last-identity lockout</b> — see {@link #disconnectableIdentities} (409); to drop the
     *       last identity a user deletes the account instead.
     * </ul>
     *
     * Reversible: the person connects the provider again in Settings. A GitHub or GitLab sign-in
     * restores the link too; a sign-in with a provider that links directly (Figma) never does. The
     * current session is account-scoped (not identity-scoped), so unlinking never logs the user out.
     */
    @Transactional
    public void unlinkIdentity(Long accountId, Long identityId) {
        // Write-lock the account's active links so two concurrent unlinks of different identities
        // serialize — otherwise both pass the last-identity guard below and drain the account to
        // zero.
        accountRepository.lockStatusForUpdate(accountId);
        List<Identity> active = identityRepository.findActiveByAccountIdForUpdate(accountId);
        Identity target = active.stream()
                .filter(il -> il.getId().equals(identityId))
                .findFirst()
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.NOT_FOUND,
                        "We could not find that connected account. It may"
                                + " have been deleted. Reload the page to see"
                                + " what is current."));
        if (!disconnectableIdentities(active).contains(identityId)) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "You cannot disconnect this account because you have no other account to sign in with."
                            + " Connect another one first, or delete your account.");
        }
        Long gitServerId = target.getServerId();
        target.setDisabledAt(clock.instant());
        // A disconnected identity serves no team placement, so its identifier is not kept (J5).
        target.setIdentifier(null);
        identityRepository.saveAndFlush(target);
        linkedRows.delete(identityId);
        authEventLogger
                .event(AuthEvent.EventType.IDENTITY_UNLINKED, AuthEvent.Result.SUCCESS)
                .account(accountId)
                .gitProvider(gitServerId)
                .identity(identityId)
                .record();
        eventPublisher.publishEvent(new AccountSecurityChangedEvent(
                accountId, AccountSecurityChangedEvent.Kind.IDENTITY_UNLINKED, clock.instant()));
    }

    /**
     * The ids of the active links that the account may remove. A link of a type that signs people in stays until
     * another link has a provider that still accepts sign-in, also when its own provider is turned off: an admin can
     * turn that provider on again. A workspace link, Slack or Outline can be disconnected at any time.
     */
    public Set<Long> disconnectableIdentities(List<Identity> active) {
        var available = signInProviders.identityServerIds();
        return active.stream()
                .filter(target -> !isSignInIdentity(target)
                        || active.stream()
                                .anyMatch(other -> !other.getId().equals(target.getId())
                                        && available.contains(other.getServerId())))
                .map(Identity::getId)
                .collect(Collectors.toUnmodifiableSet());
    }

    private boolean isSignInIdentity(Identity identity) {
        if (providers.workspaceOnly(identity.getServerId())) return false;
        String type = providers.providerTypeName(identity.getServerId());
        return Arrays.stream(LoginProvider.ProviderType.values())
                .anyMatch(provider -> provider.signsIn() && provider.name().equals(type));
    }

    public Page<Account> adminList(int page, int size) {
        int capped = Math.min(Math.max(size, 1), 200);
        return accountRepository.findAll(PageRequest.of(Math.max(page, 0), capped, Sort.by("id")));
    }

    private static void requireRemovable(Account account) {
        if (account.getAppRole() == Account.AppRole.APP_ADMIN || account.isOrganizationAdmin())
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Remove the account’s administrator roles first.");
    }

    @Transactional
    public void setOrganizationAdmin(long accountId, boolean granted, long actingAccountId) {
        var locked = accountRepository.lockOrganizationAdministrators(accountId, actingAccountId);
        if (!locked.contains(accountId)) throw accountNotFound();
        if (accountRepository
                .lockActiveRoleForShare(actingAccountId)
                .filter(Account.AppRole.APP_ADMIN.name()::equals)
                .isEmpty())
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Only an instance admin can change this role.");
        var account = requireById(accountId);
        if (account.isOrganizationAdmin() == granted) return;
        if (granted && (account.getStatus() != Account.Status.ACTIVE || accountRepository.neverClaimed(accountId)))
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Choose an active account that has signed in.");
        if (!granted
                && !accountRepository.existsByOrganizationAdminTrueAndStatusAndIdNot(Account.Status.ACTIVE, accountId))
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Appoint another organization admin first.");
        account.setOrganizationAdmin(granted);
        accountRepository.save(account);
        if (!granted) sessionRevocation.revokeAccount(accountId, IssuedJwt.RevokedReason.ADMIN_REVOKE, null, null);
        if (!authEventLogger
                .event(AuthEvent.EventType.ORGANIZATION_ROLE_CHANGED, AuthEvent.Result.SUCCESS)
                .account(accountId)
                .actingAccount(actingAccountId)
                .details("{\"organizationAdmin\":" + granted + "}")
                .recordNowInCurrentTransaction()) {
            throw new ResponseStatusException(
                    HttpStatus.SERVICE_UNAVAILABLE, "We could not record the role change. Try again.");
        }
    }

    private boolean lockTargetAndCheckForAnotherAdmin(long accountId) {
        var locked = accountRepository.lockTargetAndActiveAdmins(accountId);
        if (!locked.contains(accountId)) throw accountNotFound();
        return locked.size() > 1;
    }

    @Transactional
    public Account adminSetRole(Long accountId, @Nullable String appRole, Long actingAccountId) {
        // A request for USER can be a demotion by the time the target is locked. Read it only after the lock.
        boolean anotherAdmin =
                Account.AppRole.USER.name().equals(appRole) && lockTargetAndCheckForAnotherAdmin(accountId);
        Account account = requireById(accountId);
        if (appRole != null) {
            Account.AppRole role;
            try {
                role = Account.AppRole.valueOf(appRole);
            } catch (IllegalArgumentException e) {
                throw new ResponseStatusException(
                        HttpStatus.UNPROCESSABLE_CONTENT, "The app role is not known: " + appRole, e);
            }
            // Last-admin lockout guard: demoting the only remaining APP_ADMIN — or yourself —
            // would lock everyone out of /admin with no recovery.
            boolean isDemotion = account.getAppRole() == Account.AppRole.APP_ADMIN && role != Account.AppRole.APP_ADMIN;
            if (isDemotion) {
                if (accountId.equals(actingAccountId)) {
                    throw new ResponseStatusException(
                            HttpStatus.CONFLICT,
                            "You cannot revoke your own admin access. Ask another admin to do it.");
                }
                if (account.getStatus() == Account.Status.ACTIVE && !anotherAdmin) {
                    throw new ResponseStatusException(
                            HttpStatus.CONFLICT,
                            "You cannot revoke the last admin. Grant admin to another account" + " first.");
                }
            }
            Account.AppRole previousRole = account.getAppRole();
            if (previousRole == role) {
                return account;
            }
            // A recovery can block such an account, and an unblock makes it unclaimed again, which allows no role.
            if (role != Account.AppRole.USER && accountRepository.neverClaimed(accountId)) {
                throw new ResponseStatusException(
                        HttpStatus.CONFLICT, "Nobody has signed in to this account yet, so it cannot be an admin.");
            }
            account.setAppRole(role);
            accountRepository.save(account);
            if (isDemotion) {
                // Privilege drop must take effect promptly: revoke the demoted admin's live
                // sessions so a stripped APP_ADMIN cannot retain admin authority until the access
                // token expires. The revoked rows carry revoked_reason=ADMIN_REVOKE for forensics.
                // Promotion is
                // deliberately NOT revoked — the new role is picked up on the next silent refresh
                // with no
                // forced re-login.
                sessionRevocation.revokeAccount(accountId, IssuedJwt.RevokedReason.ADMIN_REVOKE, null, null);
            }
            // Dedicated APP_ROLE_CHANGED type so the most security-sensitive mutation (granting or
            // revoking APP_ADMIN) is queryable and alertable on the indexed event_type column. The
            // handler also requires a recent sign-in (ADR 0017), and a refusal lands on this same type.
            // Enum names are [A-Z_] only, so the inline JSON is injection-safe. previousRole/role are
            // both non-null (app_role is NOT NULL).
            authEventLogger
                    .event(AuthEvent.EventType.APP_ROLE_CHANGED, AuthEvent.Result.SUCCESS)
                    .account(accountId)
                    .actingAccount(actingAccountId)
                    .details("{\"from\":\"" + previousRole.name() + "\",\"to\":\"" + role.name() + "\"}")
                    .record();
            eventPublisher.publishEvent(RoleChangedEvent.instanceAdmin(
                    accountId,
                    previousRole == Account.AppRole.APP_ADMIN,
                    role == Account.AppRole.APP_ADMIN,
                    actingAccountId,
                    clock.instant()));
        }
        return account;
    }

    /**
     * Blocks or unblocks an account. A blocked account loses every session at once, and sign-in, token
     * renewal and installed clients refuse it until an instance admin unblocks it, so a provider sign-in
     * cannot undo the block.
     */
    @Transactional
    public Account adminSetStatus(Long accountId, Account.Status status, Long actingAccountId) {
        if (status != Account.Status.ACTIVE && status != Account.Status.BLOCKED) {
            throw new ResponseStatusException(
                    HttpStatus.UNPROCESSABLE_CONTENT, "An admin can only block or unblock an account.");
        }
        boolean block = status == Account.Status.BLOCKED;
        if (block && accountId.equals(actingAccountId)) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT, "You cannot block your own account. Ask another admin to do it.");
        }
        sessionRevocation.lockAccount(accountId);
        Account account = requireById(accountId);
        Account.Status previous = account.getStatus();
        if (previous == status) {
            if (block) {
                journal.confirmPending(PrivacyJournalKind.ACCOUNT_SUSPENDED, Map.of("accountId", accountId));
                journal.confirmPending(
                        PrivacyJournalKind.SESSION_REVOKED, Map.of("accountId", accountId, "target", "ACCOUNT"));
            }
            return account;
        }
        if (previous != Account.Status.ACTIVE && previous != Account.Status.BLOCKED) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT, "Only an active or blocked account can be blocked or unblocked.");
        }
        if (block) requireRemovable(account);
        if (block) account.block();
        else account.unblock(accountRepository.neverClaimed(accountId));
        accountRepository.save(account);
        if (block) {
            journal.record(PrivacyJournalKind.ACCOUNT_SUSPENDED, Map.of("accountId", accountId));
            sessionRevocation.revokeAccount(accountId, IssuedJwt.RevokedReason.ADMIN_REVOKE, null, null);
        }
        authEventLogger
                .event(AuthEvent.EventType.ACCOUNT_STATUS_CHANGED, AuthEvent.Result.SUCCESS)
                .account(accountId)
                .actingAccount(actingAccountId)
                .details("{\"from\":\"" + previous.name() + "\",\"to\":\""
                        + account.getStatus().name() + "\"}")
                .record();
        if (!block) {
            // A blocked account gets no mail (contacts are read for active accounts only), so the notice
            // goes out when the account can sign in again.
            eventPublisher.publishEvent(new AccountSecurityChangedEvent(
                    accountId, AccountSecurityChangedEvent.Kind.ACCOUNT_UNBLOCKED, clock.instant()));
        }
        return account;
    }

    @Transactional
    public int adminRevokeAllSessions(Long accountId, Long actingAccountId) {
        requireById(accountId); // 404 if the account does not exist
        int revoked = sessionRevocation.revokeAccount(accountId, IssuedJwt.RevokedReason.ADMIN_REVOKE, null, null);
        authEventLogger
                .event(AuthEvent.EventType.JWT_REVOKED, AuthEvent.Result.SUCCESS)
                .account(accountId)
                .actingAccount(actingAccountId)
                .details("{\"reason\":\"ADMIN_REVOKE\",\"count\":" + revoked + "}")
                .record();
        return revoked;
    }

    public Map<Identity, GitProviderRegistry.IdentityProfile> identityProfiles(List<Identity> identities) {
        var profiles =
                providers.profiles(identities.stream().map(AccountService::key).toList());
        var result = new HashMap<Identity, GitProviderRegistry.IdentityProfile>();
        for (var identity : identities) {
            var profile = profiles.get(key(identity));
            if (profile != null) result.put(identity, profile);
        }
        return result;
    }

    private static GitProviderRegistry.IdentityKey key(Identity identity) {
        return new GitProviderRegistry.IdentityKey(
                identity.getServerId(), identity.getProviderUserKey(), identity.getProviderTeamId());
    }
}
