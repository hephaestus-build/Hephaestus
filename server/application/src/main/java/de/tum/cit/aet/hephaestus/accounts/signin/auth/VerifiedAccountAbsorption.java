package de.tum.cit.aet.hephaestus.accounts.signin.auth;

import de.tum.cit.aet.hephaestus.accounts.account.auth.AccountDirectoryService;
import de.tum.cit.aet.hephaestus.accounts.account.auth.AccountJoining;
import de.tum.cit.aet.hephaestus.accounts.account.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.account.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.accounts.account.domain.AiChoice;
import de.tum.cit.aet.hephaestus.accounts.account.spi.AccountAbsorptionContributor;
import de.tum.cit.aet.hephaestus.accounts.identities.auth.IdentityKeyLock;
import de.tum.cit.aet.hephaestus.accounts.identities.domain.IdentityRepository;
import de.tum.cit.aet.hephaestus.accounts.signin.oauth.VerifiedAccountClaim;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PrivacyJournal;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PrivacyJournalKind;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import java.util.List;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
@ConditionalOnServerRole
@WorkspaceAgnostic("Exact human identity ownership spans workspaces")
@RequiredArgsConstructor
public class VerifiedAccountAbsorption {
    private final AccountRepository accounts;
    private final IdentityRepository identities;
    private final List<AccountAbsorptionContributor> contributors;
    private final IdentityKeyLock identityKeys;
    private final RowSweepAdmission sweepAdmission;
    private final PrivacyJournal journal;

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

    private static ResponseStatusException conflict(String message) {
        return new ResponseStatusException(HttpStatus.CONFLICT, message);
    }
}
