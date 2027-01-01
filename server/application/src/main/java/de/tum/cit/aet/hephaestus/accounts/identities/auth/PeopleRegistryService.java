package de.tum.cit.aet.hephaestus.accounts.identities.auth;

import de.tum.cit.aet.hephaestus.accounts.account.auth.AccountDirectoryService;
import de.tum.cit.aet.hephaestus.accounts.account.auth.AccountJoining;
import de.tum.cit.aet.hephaestus.accounts.account.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.account.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.accounts.account.domain.AiChoice;
import de.tum.cit.aet.hephaestus.accounts.account.spi.AccountAbsorptionContributor;
import de.tum.cit.aet.hephaestus.accounts.account.spi.HumanAccount;
import de.tum.cit.aet.hephaestus.accounts.account.spi.HumanAccount.Refusal;
import de.tum.cit.aet.hephaestus.accounts.identities.domain.Identity;
import de.tum.cit.aet.hephaestus.accounts.identities.domain.IdentityRepository;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.PeopleRegistry;
import de.tum.cit.aet.hephaestus.accounts.privacy.adapter.RowSweepAdmission;
import de.tum.cit.aet.hephaestus.accounts.signin.oauth.VerifiedAccountClaim;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PrivacyJournal;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PrivacyJournalKind;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import java.time.Instant;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
@ConditionalOnServerRole
@WorkspaceAgnostic("Exact human identity ownership spans workspaces")
@RequiredArgsConstructor
public class PeopleRegistryService implements PeopleRegistry {
    private final AccountRepository accounts;
    private final IdentityRepository identities;
    private final List<AccountAbsorptionContributor> contributors;
    private final IdentityKeyLock identityKeys;
    private final RowSweepAdmission sweepAdmission;
    private final EntityManager entityManager;
    private final PrivacyJournal journal;

    /** A verified link can replace a disconnect. Roster imports and ordinary sign-ins cannot move ownership. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void releaseDisconnectedLinks(PersonIdentity identity, long linkingAccountId) {
        lockIdentity(identity);
        // Erasure includes disabled keys. Keeping the old row would give that key two owners.
        // Deleting it clears the audit foreign key without moving the old account's history.
        identities.deleteDisconnectedLinksOfOtherAccounts(
                identity.serverId(), identity.subject(), identity.providerTeamId(), linkingAccountId);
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
    @Transactional(readOnly = true)
    public boolean isErasing(long accountId) {
        return accounts.findStatuses(List.of(accountId)).stream()
                .allMatch(row -> "DELETING".equals(row.getStatus()) || "DELETED".equals(row.getStatus()));
    }

    @Override
    @Transactional
    public HumanAccount ensureHuman(PersonIdentity identity, String displayName) {
        if (displayName.isBlank()) throw new IllegalArgumentException("A human display name is required");
        return ensure(identity, displayName, null);
    }

    /**
     * Like {@link #ensureHuman}, for a restore recovery, which knows an identity but no name. The next member sync or
     * the first sign-in names the account.
     *
     * @param linkedAt when the person linked the identity, or null for now. The sign-in compares it with the date of
     *     the provider account, so a later holder of the same user ID is refused
     */
    @Transactional
    public HumanAccount ensureUnnamed(PersonIdentity identity, @Nullable Instant linkedAt) {
        return ensure(identity, "", linkedAt);
    }

    private HumanAccount ensure(PersonIdentity identity, String displayName, @Nullable Instant linkedAt) {
        // Each refusal is a result, never an exception: thrown here, it would mark the caller's whole transaction
        // rollback-only, and a roster reconciliation would lose every other person's grant with it (#6185).
        if (!identityKeys.tryHoldAndLock(List.of(identity)))
            return new HumanAccount.Refused(Refusal.ERASED, owner(identity).orElse(null));
        var existing = identities.findByExactKey(identity.serverId(), identity.subject(), identity.providerTeamId());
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
            if (account.getDisplayName().isBlank()) account.setDisplayName(displayName);
            return new HumanAccount.Ensured(Objects.requireNonNull(account.getId()));
        }
        var account = Account.unclaimed(displayName);
        accounts.saveAndFlush(account);
        var row = new Identity();
        row.setAccount(account);
        row.setServerId(identity.serverId());
        row.setProviderUserKey(identity.subject());
        row.setProviderTeamId(identity.providerTeamId());
        row.setLinkedVia(Identity.LinkedVia.ROSTER);
        identities.saveAndFlush(row);
        if (linkedAt != null) identities.restoreLinkedAt(row.getId(), linkedAt);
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
                        .filter(row -> row.getServerId().equals(identity.serverId())
                                && row.getProviderTeamId().isEmpty())
                        .map(Identity::getProviderUserKey)
                        .toList())
                .orElse(List.of());
    }

    private Optional<Long> owner(PersonIdentity identity) {
        return identities.findByExactKey(identity.serverId(), identity.subject(), identity.providerTeamId()).stream()
                .findFirst()
                .flatMap(row -> identities.findOwnerId(row.getId()));
    }

    @Override
    @Transactional
    public long claim(PersonIdentity identity) {
        lockIdentity(identity);
        var row = identities.findByExactKey(identity.serverId(), identity.subject(), identity.providerTeamId()).stream()
                .findFirst()
                .orElseThrow(() -> conflict("This identity has no account to claim."));
        var account = lockedOwner(row);
        boolean first = account.getStatus() == Account.Status.UNCLAIMED;
        if (first) account.claim();
        if (account.getStatus() != Account.Status.ACTIVE) throw conflict("This account cannot sign in.");
        row.setDisabledAt(null);
        row.setLinkedVia(Identity.LinkedVia.SIGN_IN);
        identities.saveAndFlush(row);
        accounts.saveAndFlush(account);
        long accountId = Objects.requireNonNull(account.getId());
        if (first) for (var contributor : contributors) contributor.claimedInPlace(accountId);
        return accountId;
    }

    @Transactional
    public void absorbUnclaimed(VerifiedAccountClaim claim) {
        long claimedAccountId = claim.getClaimedAccountId();
        long unclaimedAccountId = claim.getUnclaimedAccountId();
        var verifiedIdentity = claim.getIdentity();
        if (claimedAccountId == unclaimedAccountId) return;
        var sourceIdentities = identities.findByAccount_Id(unclaimedAccountId);
        var sourceKeys = sourceIdentities.stream()
                .map(i -> PersonIdentity.of(i.getServerId(), i.getProviderUserKey(), i.getProviderTeamId()))
                .toList();
        switch (AccountJoining.ownership(sourceKeys, verifiedIdentity)) {
            case EMPTY -> throw conflict("The unclaimed account has no identity.");
            case MISMATCH -> throw conflict("The verified identity does not own this account.");
            case VERIFIED -> identityKeys.holdAndLock(sourceKeys);
        }
        // The keys, then the workspace rows, then the account rows: the order of a member sync (ProviderSyncLocks).
        for (var contributor : contributors) contributor.beforeAbsorb(claimedAccountId, unclaimedAccountId);
        var first = accounts.findByIdForUpdate(Math.min(claimedAccountId, unclaimedAccountId))
                .orElseThrow(() -> conflict("This account is unavailable."));
        var second = accounts.findByIdForUpdate(Math.max(claimedAccountId, unclaimedAccountId))
                .orElseThrow(() -> conflict("This account is unavailable."));
        var target = claimedAccountId < unclaimedAccountId ? first : second;
        var source = claimedAccountId < unclaimedAccountId ? second : first;
        if (!AccountJoining.mayJoin(source.getStatus(), target.getStatus()))
            throw conflict("Only an unclaimed account can be absorbed by its verified owner.");
        if (!identities.lockActiveIdentity(
                unclaimedAccountId,
                verifiedIdentity.serverId(),
                verifiedIdentity.subject(),
                verifiedIdentity.providerTeamId())) throw conflict("The verified identity does not own this account.");
        sweepAdmission.admitAccountAbsorption(claim);
        for (var contributor : contributors) contributor.absorb(claimedAccountId, unclaimedAccountId);
        accounts.flush();
        for (var contributor : contributors) contributor.afterAbsorb(claimedAccountId, unclaimedAccountId);
        for (var contributor : contributors.reversed()) contributor.finish(claimedAccountId, unclaimedAccountId);
        var joined = AccountJoining.answers(answersOf(source), answersOf(target));
        target.setFeedbackDeliveryEnabled(joined.delivery());
        target.setAiChoice(joined.choice());
        target.setAiChoiceAt(joined.at());
        target.setAiChoiceWording(joined.wording());
        target.setAiPersonalScopeAt(joined.personalScopeAt());
        accounts.save(target);
        accounts.delete(source);
        // The claim that follows reads the target again, which drops a change that is not in the database yet.
        accounts.flush();
        recordChoiceAgain(target);
    }

    private static AccountJoining.Answers answersOf(Account account) {
        return new AccountJoining.Answers(
                account.isFeedbackDeliveryEnabled(),
                account.getAiChoice(),
                account.getAiChoiceAt(),
                account.getAiChoiceWording(),
                account.getAiPersonalScopeAt());
    }

    /**
     * The choice now also covers the identities that joined the account. An earlier fact does not name them, and a
     * restored backup can hold them under an account of their own. The choice keeps the time it was made. A blocked
     * account links nothing, and a membership that either account still has stands, so neither is recorded again.
     */
    private void recordChoiceAgain(Account account) {
        var choice = account.getAiChoice();
        if (choice == null || choice == AiChoice.CLOUD) return;
        journal.record(
                PrivacyJournalKind.AI_CHOICE_NARROWED,
                AccountDirectoryService.narrowedAiChoice(
                        Objects.requireNonNull(account.getId()),
                        choice,
                        Objects.requireNonNull(account.getAiChoiceAt()),
                        account.getAiChoiceWording()));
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
