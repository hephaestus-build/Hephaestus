package de.tum.cit.aet.hephaestus.accounts.privacy.auth;

import de.tum.cit.aet.hephaestus.accounts.account.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.account.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.accounts.signin.audit.SignInErasure;
import de.tum.cit.aet.hephaestus.platform.privacy.AccountErasure;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.ActorPlaces;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.AuditErasure;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PrivacyJournal;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PrivacyJournalKind;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.Map;
import java.util.TreeSet;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Separate bean so each account purge crosses the transactional proxy and rolls back independently.
 */
@ConditionalOnServerRole
@Component
@OwnerScope.StoredOwnerOperation
public class AccountPurger {

    private static final Logger log = LoggerFactory.getLogger(AccountPurger.class);

    // The erased tombstone still needs a non-null display name.
    public static final String TOMBSTONE_DISPLAY_NAME = "deleted-account";

    private final AccountRepository accountRepository;
    private final AccountErasureRepository erasureRepository;
    private final ObjectProvider<AccountErasure> personErasure;
    private final PrivacyJournal journal;
    private final AuditErasure audit;
    private final ActorPlaces places;
    private final SignInErasure signIn;

    public AccountPurger(
            AccountRepository accountRepository,
            AccountErasureRepository erasureRepository,
            ObjectProvider<AccountErasure> personErasure,
            PrivacyJournal journal,
            AuditErasure audit,
            ActorPlaces places,
            SignInErasure signIn) {
        this.signIn = signIn;
        this.places = places;
        this.audit = audit;
        this.accountRepository = accountRepository;
        this.erasureRepository = erasureRepository;
        this.personErasure = personErasure;
        this.journal = journal;
    }

    public void purge(Long accountId) {
        personErasure.getObject().eraseForAccount(accountId);
    }

    /** The person-erasure step and its receipt must commit or roll back in the same transaction. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void purgeInCurrentTransaction(Long accountId) {
        purgeRows(accountId);
    }

    /**
     * Clears the audit rows that a request stored about an account after its erasure. The row of an account is visible
     * only in its own organization, so the erased accounts are read before the visits.
     */
    @Transactional
    public void anonymizeLateAuditRows() {
        var erased = erasureRepository.findErased().toArray(Long[]::new);
        if (erased.length == 0) return;
        audit.findRoleSubjects(erased).forEach(this::anonymizeRoleSubject);
        places.inOrganizations(organization -> {
            var actors = new TreeSet<>(signIn.findActors(erased));
            actors.addAll(audit.findActors(erased));
            actors.forEach(this::anonymizeActor);
        });
    }

    private void purgeRows(Long accountId) {
        // Lock the account before its child rows, in the same order as token issuance and export generation.
        accountRepository.lockStatusForUpdate(accountId);
        // Children carry ON DELETE CASCADE on account_id, but we keep the account tombstone, so the
        // cascade is not triggered — delete the personal/auth child rows explicitly.
        erasureRepository.deleteFeatures(accountId);
        erasureRepository.deletePublicActivityHiddenByDefault(accountId);
        anonymizeActor(accountId);
        anonymizeRoleSubject(accountId);
        erasureRepository.deleteSignInHandoffs(accountId);
        // Sessions before tokens, the order every session operation locks them in.
        erasureRepository.deleteClientSessions(accountId);
        erasureRepository.deleteIssuedTokens(accountId);
        erasureRepository.unlinkConsentDecisions(accountId);
        // Each module erases its own rows, inside this transaction.
        personErasure.getObject().eraseReferences(accountId);
        erasureRepository.deleteIdentities(accountId);
        // Source writes precede export row locks, including the deferred expiry sweep.
        erasureRepository.deleteExports(accountId);
        // Both a self-deletion and an administrator's erasure of a person end here.
        journal.record(PrivacyJournalKind.ACCOUNT_ERASED, Map.of("accountId", accountId));

        Account account = accountRepository.findById(accountId).orElse(null);
        if (account == null) {
            return;
        }
        account.markDeleted();
        account.setDisplayName(TOMBSTONE_DISPLAY_NAME);
        account.setPrimaryEmail(null);
        account.setPrimaryEmailVerifiedAt(null);
        account.setAiChoice(null);
        account.setAiChoiceAt(null);
        account.setAiChoiceWording(null);
        account.setAiPersonalScopeAt(null);
        account.setFirstAgreementAnsweredAt(null);
        account.setRestoreNoticeDismissedAt(null);
        account.setFeedbackDeliveryEnabled(false);
        account.setPublicActivityVisible(false);
        account.setTimeZone(null);
        accountRepository.save(account);
        log.info("auth.account: hard-deleted accountId={} (purged account-owned rows," + " status=DELETED)", accountId);
    }

    // Erasure clears personal audit columns while retaining the security and configuration event history.
    private void anonymizeActor(Long accountId) {
        int redacted = signIn.redactAuthEvents(accountId);
        if (redacted > 0) {
            log.info("auth.account: anonymized {} auth_event row(s) for erased accountId={}", redacted, accountId);
        }

        int unlinked = audit.unlinkConfigAuditEvents(accountId);
        if (unlinked > 0) {
            log.info(
                    "auth.account: unlinked {} config_audit_event row(s) for erased accountId={}", unlinked, accountId);
        }
    }

    private void anonymizeRoleSubject(Long accountId) {
        int erased = audit.eraseRoleSubject(accountId);
        if (erased > 0) {
            log.info(
                    "auth.account: erased the subject of {} config_audit_event row(s) for erased accountId={}",
                    erased,
                    accountId);
        }
    }
}
