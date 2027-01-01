package de.tum.cit.aet.hephaestus.accounts.privacy.consent;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import de.tum.cit.aet.hephaestus.accounts.account.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.account.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.accounts.account.spi.ResearchParticipationQuery.GrantStanding;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PrivacyJournal;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Supplier;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** An answer counts only for the wording that the person saw. */
class ConsentRewordingIntegrationTest extends BaseIntegrationTest {

    private static final String EARLIER_WORDING = "2026-12-28";

    @Autowired
    private ConsentDecisionRepository decisions;

    @Autowired
    private AccountRepository accounts;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate jdbc;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @Autowired
    private PrivacyJournal journal;

    private ConsentService service;

    // Built here rather than configured, so the test shares the cached application context.
    @BeforeEach
    void setUp() {
        service = new ConsentService(decisions, accounts, new ConsentProperties("AET"), mock(PrivacyJournal.class));
    }

    // The service is not a bean here, so the transaction its Spring proxy would open is opened by hand.
    private ConsentService.ConsentStatusDTO complete(long accountId, ConsentService.FirstLoginConsentDTO request) {
        return inTransaction(() -> service.completeFirstLogin(accountId, request));
    }

    private <T> T inTransaction(Supplier<T> work) {
        return Objects.requireNonNull(new TransactionTemplate(transactionManager).execute(status -> work.get()));
    }

    @Test
    void shouldAskAnAccountOnAnEarlierWordingExactlyOnceMore() {
        Account account = accounts.save(new Account("Rewording participant"));
        long id = Objects.requireNonNull(account.getId());
        for (ConsentDecision.Purpose purpose : ConsentDecision.Purpose.values()) {
            decisions.save(new ConsentDecision(
                    account,
                    purpose,
                    true,
                    ConsentDecision.Mechanism.FIRST_LOGIN_INTERSTITIAL,
                    EARLIER_WORDING,
                    purpose == ConsentDecision.Purpose.RESEARCH_PARTICIPATION ? "AET" : null));
        }

        var before = service.status(id);
        assertThat(before.completed()).isFalse();
        assertThat(before.participateInResearch()).isFalse();
        assertThat(inTransaction(() -> service.currentGrants(List.of(id)))).isEmpty();

        var request = new ConsentService.FirstLoginConsentDTO(ConsentService.WORDING_VERSION, true, true, "AET");
        var after = complete(id, request);
        assertThat(after.completed()).isTrue();
        assertThat(after.participateInResearch()).isTrue();

        complete(id, request);
        assertThat(service.status(id).completed()).isTrue();
        assertThat(versionsOf(id))
                .as("three decisions on the earlier wording stay as history, three more are added once")
                .containsExactlyInAnyOrder(
                        EARLIER_WORDING,
                        EARLIER_WORDING,
                        EARLIER_WORDING,
                        ConsentService.WORDING_VERSION,
                        ConsentService.WORDING_VERSION,
                        ConsentService.WORDING_VERSION);
    }

    @Test
    void shouldRecordWithdrawalAndANewGrantWithoutRevivingTheOldGrant() {
        long id = recordConsent();
        long originalGrant = latestResearchId(id);
        assertThat(inTransaction(() -> service.grantStandings(Map.of(id, originalGrant))))
                .containsEntry(id, GrantStanding.CURRENT);

        inTransaction(() -> service.setResearchParticipation(
                id, new ConsentService.ResearchConsentDTO(ConsentService.WORDING_VERSION, false, "AET")));

        assertThat(service.participates(id)).isFalse();
        assertThat(inTransaction(() -> service.currentGrants(List.of(id)))).isEmpty();
        assertThat(inTransaction(() -> service.grantStandings(Map.of(id, originalGrant))))
                .containsEntry(id, GrantStanding.WITHDRAWN);

        inTransaction(() -> service.setResearchParticipation(
                id, new ConsentService.ResearchConsentDTO(ConsentService.WORDING_VERSION, true, "AET")));

        long newGrant = latestResearchId(id);
        assertThat(newGrant).isNotEqualTo(originalGrant);
        assertThat(inTransaction(() -> service.currentGrants(List.of(id))))
                .containsExactlyInAnyOrderEntriesOf(Map.of(id, newGrant));
        assertThat(inTransaction(() -> service.grantStandings(Map.of(id, originalGrant))))
                .containsEntry(id, GrantStanding.WITHDRAWN);
        assertThat(versionsOf(id))
                .containsExactlyInAnyOrder(
                        ConsentService.WORDING_VERSION,
                        ConsentService.WORDING_VERSION,
                        ConsentService.WORDING_VERSION,
                        ConsentService.WORDING_VERSION,
                        ConsentService.WORDING_VERSION);
    }

    @Test
    void shouldJournalAWithdrawalWhenTheResearchOrganisationChanges() {
        long id = recordConsent();
        long originalGrant = latestResearchId(id);
        service = new ConsentService(decisions, accounts, new ConsentProperties("New research organisation"), journal);

        complete(
                id,
                new ConsentService.FirstLoginConsentDTO(
                        ConsentService.WORDING_VERSION, true, false, "New research organisation"));

        assertThat(inTransaction(() -> service.grantStandings(Map.of(id, originalGrant))))
                .containsEntry(id, GrantStanding.WITHDRAWN);
        assertThat(jdbc.queryForList("""
            SELECT refs->>'consentId' FROM privacy_journal
            WHERE kind='CONSENT_WITHDRAWN' AND refs->>'accountId'=?
            """, String.class, Long.toString(id)))
                .containsExactly(Long.toString(originalGrant));
    }

    private long recordConsent() {
        Account account = accounts.save(new Account("Research participant"));
        for (ConsentDecision.Purpose purpose : ConsentDecision.Purpose.values()) {
            decisions.save(new ConsentDecision(
                    account,
                    purpose,
                    true,
                    ConsentDecision.Mechanism.FIRST_LOGIN_INTERSTITIAL,
                    ConsentService.WORDING_VERSION,
                    purpose == ConsentDecision.Purpose.RESEARCH_PARTICIPATION ? "AET" : null));
        }
        return Objects.requireNonNull(account.getId());
    }

    private long latestResearchId(long accountId) {
        return Objects.requireNonNull(decisions
                .findFirstByAccountIdAndPurposeOrderByOccurredAtDescIdDesc(
                        accountId, ConsentDecision.Purpose.RESEARCH_PARTICIPATION)
                .orElseThrow()
                .getId());
    }

    private List<@Nullable String> versionsOf(long accountId) {
        return jdbc.queryForList(
                "SELECT notice_version FROM consent_decision WHERE account_id = ?", String.class, accountId);
    }
}
