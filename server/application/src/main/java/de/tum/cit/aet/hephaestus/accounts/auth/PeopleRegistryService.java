package de.tum.cit.aet.hephaestus.accounts.auth;

import de.tum.cit.aet.hephaestus.accounts.auth.adapter.RowSweepAdmission;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.Identity;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.IdentityRepository;
import de.tum.cit.aet.hephaestus.accounts.auth.oauth.AccountProvisioningService;
import de.tum.cit.aet.hephaestus.accounts.auth.oauth.VerifiedAccountClaim;
import de.tum.cit.aet.hephaestus.accounts.auth.spi.AccountAbsorptionContributor;
import de.tum.cit.aet.hephaestus.accounts.auth.spi.HumanAccount;
import de.tum.cit.aet.hephaestus.accounts.auth.spi.HumanAccount.Refusal;
import de.tum.cit.aet.hephaestus.accounts.auth.spi.PeopleRegistry;
import de.tum.cit.aet.hephaestus.accounts.auth.spi.ProviderAccountCreation;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import java.time.Duration;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import lombok.RequiredArgsConstructor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.security.oauth2.core.OAuth2AuthenticationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
@ConditionalOnServerRole
@WorkspaceAgnostic("Exact human identity ownership spans workspaces")
@RequiredArgsConstructor
public class PeopleRegistryService implements PeopleRegistry {
    private static final Logger log = LoggerFactory.getLogger(PeopleRegistryService.class);

    /** The provider's clock and ours can differ, and a member sync can file a person seconds after their account. */
    private static final Duration CLOCK_DIFFERENCE = Duration.ofMinutes(5);

    private final AccountRepository accounts;
    private final IdentityRepository identities;
    private final List<AccountAbsorptionContributor> contributors;
    private final IdentityKeyLock identityKeys;
    private final RowSweepAdmission sweepAdmission;
    private final EntityManager entityManager;

    /**
     * Refuses a sign-in whose provider account cannot be the one that a stored identity names. The sign-in calls this
     * before it writes anything. A member sync can store the identity after that, so {@link #claim} and
     * {@link #absorbUnclaimed} check again under the identity's key.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void requireSamePerson(PersonIdentity identity, ProviderAccountCreation creation) {
        identities
                .findByExactKey(identity.providerId(), identity.subject(), identity.teamKey())
                .forEach(row -> requireSamePerson(row, creation));
    }

    /** A verified link can replace a disconnect. Roster imports and ordinary sign-ins cannot move ownership. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void releaseDisconnectedLinks(PersonIdentity identity, long linkingAccountId) {
        lockIdentity(identity);
        // Erasure includes disabled keys. Keeping the old row would give that key two owners.
        // Deleting it clears the audit foreign key without moving the old account's history.
        identities.deleteDisconnectedLinksOfOtherAccounts(
                identity.providerId(), identity.subject(), identity.teamKey(), linkingAccountId);
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void holdBeforeEnsuring(Collection<PersonIdentity> identities) {
        identityKeys.holdBeforeAdmission(List.copyOf(identities));
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public HeldAccounts holdAccounts(Collection<PersonIdentity> people) {
        // The caller holds the keys, so each owner stays fixed, and so does a status read without a lock: only an
        // erasure admission sets DELETING, under the keys held exclusively, and DELETING never goes back. The row of an
        // account being erased stays unlocked, because its erasure steps hold it while they wait for workspaces.
        var ids = new TreeSet<Long>();
        people.forEach(identity -> owner(identity).ifPresent(ids::add));
        Set<Long> erasing = new HashSet<>();
        if (!ids.isEmpty())
            accounts.findStatuses(ids).stream()
                    .filter(row -> "DELETING".equals(row.getStatus()) || "DELETED".equals(row.getStatus()))
                    .forEach(row -> erasing.add(row.getId()));
        Set<Long> held = new HashSet<>();
        for (long id : ids)
            if (!erasing.contains(id)) accounts.findByIdForUpdate(id).ifPresent(account -> held.add(id));
        return new HeldAccounts(Set.copyOf(held), Set.copyOf(erasing));
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean tryHoldUnerased(long accountId) {
        return accounts.tryLockStatusForShare(accountId)
                .filter(status -> !"DELETING".equals(status) && !"DELETED".equals(status))
                .isPresent();
    }

    @Override
    @Transactional
    public HumanAccount ensureHuman(PersonIdentity identity, String displayName) {
        if (displayName.isBlank()) throw new IllegalArgumentException("A human display name is required");
        // Each refusal is a result, never an exception: thrown here, it would mark the caller's whole transaction
        // rollback-only, and a roster reconciliation would lose every other person's grant with it (#6185).
        if (!identityKeys.tryHoldAndLock(List.of(identity)))
            return new HumanAccount.Refused(Refusal.ERASED, owner(identity).orElse(null));
        var existing = identities.findByExactKey(identity.providerId(), identity.subject(), identity.teamKey());
        if (!existing.isEmpty()) {
            var row = existing.getFirst();
            Long ownerId = identities.findOwnerId(row.getId()).orElse(null);
            if (row.getDisabledAt() != null) return new HumanAccount.Refused(Refusal.DISABLED, ownerId);
            var account =
                    ownerId == null ? null : accounts.findByIdForUpdate(ownerId).orElse(null);
            if (account == null) return new HumanAccount.Refused(Refusal.OWNER_ERASED, null);
            row.setAccount(account);
            if (account.getStatus() == Account.Status.DELETING || account.getStatus() == Account.Status.DELETED)
                return new HumanAccount.Refused(Refusal.OWNER_ERASED, ownerId);
            return new HumanAccount.Ensured(Objects.requireNonNull(account.getId()));
        }
        var account = Account.unclaimed(displayName);
        accounts.saveAndFlush(account);
        var row = new Identity();
        row.setAccount(account);
        row.setProviderId(identity.providerId());
        row.setProviderUserKey(identity.subject());
        row.setTeamKey(identity.teamKey());
        row.setLinkedVia(Identity.LinkedVia.ROSTER);
        identities.saveAndFlush(row);
        return new HumanAccount.Ensured(Objects.requireNonNull(account.getId()));
    }

    @Override
    @Transactional
    public Optional<Long> findHuman(PersonIdentity identity) {
        return owner(identity);
    }

    @Override
    @Transactional(readOnly = true)
    public List<String> linkedSubjects(PersonIdentity identity) {
        return owner(identity)
                .map(accountId -> identities.findByAccount_Id(accountId).stream()
                        .filter(row -> row.getProviderId().equals(identity.providerId())
                                && row.getTeamKey().isEmpty())
                        .map(Identity::getProviderUserKey)
                        .toList())
                .orElse(List.of());
    }

    private Optional<Long> owner(PersonIdentity identity) {
        return identities.findByExactKey(identity.providerId(), identity.subject(), identity.teamKey()).stream()
                .findFirst()
                .flatMap(row -> identities.findOwnerId(row.getId()));
    }

    @Override
    @Transactional
    public long claim(PersonIdentity identity, ProviderAccountCreation creation) {
        lockIdentity(identity);
        var row = identities.findByExactKey(identity.providerId(), identity.subject(), identity.teamKey()).stream()
                .findFirst()
                .orElseThrow(() -> conflict("This identity has no account to claim."));
        var account = lockedOwner(row);
        if (account.getStatus() == Account.Status.UNCLAIMED) {
            requireSamePerson(row, creation);
            account.claim();
        }
        if (account.getStatus() != Account.Status.ACTIVE) throw conflict("This account cannot sign in.");
        row.setDisabledAt(null);
        row.setLinkedVia(Identity.LinkedVia.SIGN_IN);
        identities.saveAndFlush(row);
        accounts.save(account);
        return Objects.requireNonNull(account.getId());
    }

    @Transactional
    public void absorbUnclaimed(VerifiedAccountClaim claim) {
        long claimedAccountId = claim.getClaimedAccountId();
        long unclaimedAccountId = claim.getUnclaimedAccountId();
        var verifiedIdentity = claim.getIdentity();
        if (claimedAccountId == unclaimedAccountId) return;
        var sourceIdentities = identities.findByAccount_Id(unclaimedAccountId);
        if (sourceIdentities.isEmpty()) throw conflict("The unclaimed account has no identity.");
        var sourceKeys =
                sourceIdentities.stream().map(PeopleRegistryService::keyOf).toList();
        var claimed = sourceIdentities.stream()
                .filter(row -> keyOf(row).equals(verifiedIdentity))
                .findFirst()
                .orElseThrow(() -> conflict("The verified identity does not own this account."));
        requireSamePerson(claimed, claim.getCreation());
        identityKeys.holdAndLock(sourceKeys);
        // The keys, then the workspace rows, then the account rows: the order of a member sync (ProviderSyncLocks).
        for (var contributor : contributors) contributor.beforeAbsorb(claimedAccountId, unclaimedAccountId);
        var first = accounts.findByIdForUpdate(Math.min(claimedAccountId, unclaimedAccountId))
                .orElseThrow(() -> conflict("This account is unavailable."));
        var second = accounts.findByIdForUpdate(Math.max(claimedAccountId, unclaimedAccountId))
                .orElseThrow(() -> conflict("This account is unavailable."));
        var target = claimedAccountId < unclaimedAccountId ? first : second;
        var source = claimedAccountId < unclaimedAccountId ? second : first;
        if (source.getStatus() != Account.Status.UNCLAIMED
                || (target.getStatus() != Account.Status.ACTIVE && target.getStatus() != Account.Status.BLOCKED))
            throw conflict("Only an unclaimed account can be absorbed by its verified owner.");
        if (!identities.lockActiveIdentity(
                unclaimedAccountId,
                verifiedIdentity.providerId(),
                verifiedIdentity.subject(),
                verifiedIdentity.teamKey())) throw conflict("The verified identity does not own this account.");
        sweepAdmission.admitAccountAbsorption(claim);
        for (var contributor : contributors) contributor.absorb(claimedAccountId, unclaimedAccountId);
        accounts.flush();
        for (var contributor : contributors) contributor.afterAbsorb(claimedAccountId, unclaimedAccountId);
        for (var contributor : contributors.reversed()) contributor.finish(claimedAccountId, unclaimedAccountId);
        target.setFeedbackDeliveryEnabled(target.isFeedbackDeliveryEnabled() && source.isFeedbackDeliveryEnabled());
        // An unclaimed account never signed in, so it never answered the public activity question:
        // the claimed account's own answer, or its absence, stands.
        var sourceChoiceAt = source.getAiChoiceAt();
        var targetChoiceAt = target.getAiChoiceAt();
        if (sourceChoiceAt != null && (targetChoiceAt == null || sourceChoiceAt.isAfter(targetChoiceAt))) {
            target.setAiChoice(source.getAiChoice());
            target.setAiChoiceAt(sourceChoiceAt);
            // The unclaimed account never confirmed that a choice covers personal conversations.
            target.setAiPersonalScopeAt(null);
        }
        accounts.save(target);
        accounts.delete(source);
        // The claim that follows reads the target again, which drops a change that is not in the database yet.
        accounts.flush();
    }

    /**
     * Hephaestus stores an identity after the provider created its account. A later creation date therefore names another
     * provider account that got the same user ID. Without a date, only a person who signed in before gets in, so that a
     * fault at the provider locks nobody out of their own account.
     */
    private static void requireSamePerson(Identity stored, ProviderAccountCreation creation) {
        switch (creation) {
            case ProviderAccountCreation.NotCompared ignored -> {}
            case ProviderAccountCreation.At at -> {
                if (at.date().isAfter(stored.getLinkedAt().plus(CLOCK_DIFFERENCE)))
                    throw uncertain(stored, "the provider account is newer than the stored identity");
            }
            case ProviderAccountCreation.Missing ignored -> {
                if (stored.getAccount().getStatus() == Account.Status.UNCLAIMED)
                    throw uncertain(stored, "the provider stated no creation date for an unclaimed account");
                log.warn(
                        "auth.claim: not compared, the provider stated no creation date for a claimed account identityId={}",
                        stored.getId());
            }
        }
    }

    private static OAuth2AuthenticationException uncertain(Identity stored, String reason) {
        log.warn("auth.claim: refused, {} identityId={}", reason, stored.getId());
        return new OAuth2AuthenticationException(AccountProvisioningService.IDENTITY_UNCERTAIN);
    }

    private static PersonIdentity keyOf(Identity row) {
        return PersonIdentity.of(row.getProviderId(), row.getProviderUserKey(), row.getTeamKey());
    }

    private Account lockedOwner(Identity identity) {
        long ownerId =
                identities.findOwnerId(identity.getId()).orElseThrow(() -> conflict("This account is unavailable."));
        var account = accounts.findById(ownerId).orElseThrow(() -> conflict("This account is unavailable."));
        // A locking query refuses an account that this transaction read before another sign-in claimed it.
        entityManager.refresh(account, LockModeType.PESSIMISTIC_WRITE);
        identity.setAccount(account);
        return account;
    }

    private void lockIdentity(PersonIdentity identity) {
        identityKeys.holdAndLock(List.of(identity));
    }

    private static ResponseStatusException conflict(String message) {
        return new ResponseStatusException(HttpStatus.CONFLICT, message);
    }
}
