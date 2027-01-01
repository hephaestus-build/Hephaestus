package de.tum.cit.aet.hephaestus.accounts.account.auth;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.account.AccountPreferencesQueryAdapter;
import de.tum.cit.aet.hephaestus.accounts.account.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.account.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.accounts.account.domain.AiChoice;
import de.tum.cit.aet.hephaestus.accounts.account.spi.AccountDirectory;
import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identities.domain.Identity;
import de.tum.cit.aet.hephaestus.accounts.identities.domain.IdentityRepository;
import de.tum.cit.aet.hephaestus.accounts.identities.people.People;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.AccountIdentityQuery;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.MemberAiPreferences;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

class AccountChoiceIntegrationTest extends BaseIntegrationTest {
    @Autowired
    private People accountReads;

    @Autowired
    private AccountDirectory directory;

    @Autowired
    private AccountDirectoryService exports;

    @Autowired
    private AccountRepository accounts;

    @Autowired
    private IdentityRepository identities;

    @Autowired
    private IdentityProviderRepository providers;

    @Autowired
    private AccountIdentityQuery identityQuery;

    @Autowired
    private AccountPreferencesQueryAdapter preferences;

    @Autowired
    private MemberAiPreferences aiPreferences;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate jdbc;

    @Test
    void shouldReadTheCurrentRoleEvenWhenTheAccountIsCached(@Autowired TransactionTemplate transactions) {
        transactions.executeWithoutResult(status -> {
            var admin = new Account("Workspace owner");
            admin.setAppRole(Account.AppRole.APP_ADMIN);
            var id = Objects.requireNonNull(accounts.saveAndFlush(admin).getId());
            var member = Objects.requireNonNull(
                    accounts.saveAndFlush(new Account("Member")).getId());
            var one = accountReads.find(id).orElseThrow();
            var group = accountReads.findAll(List.of(id, member));
            assertThat(group).containsOnlyKeys(id, member).containsEntry(id, one);
            assertThat(one.active()).isTrue();
            assertThat(accountReads.activeInstanceAdmin(id)).contains(true);
            assertThat(accountReads.activeInstanceAdmin(member)).contains(false);

            jdbc.update("UPDATE account SET status = 'BLOCKED' WHERE id = ?", id);
            assertThat(admin.getStatus()).isEqualTo(Account.Status.ACTIVE);
            assertThat(accountReads.activeInstanceAdmin(id)).isEmpty();
            status.setRollbackOnly();
        });
    }

    @Test
    void shouldUseOneChoiceAndDeliverySettingWhenTwoScmIdentitiesAndSlackResolveTheSameAccount() {
        var account = accounts.saveAndFlush(new Account("Choice developer"));
        long accountId = Objects.requireNonNull(account.getId());
        var github = identity(account, IdentityProviderType.GITHUB, "https://github.com", "");
        var gitlab = identity(account, IdentityProviderType.GITLAB, "https://gitlab.com", "");
        var slack = identity(account, IdentityProviderType.SLACK, "https://slack.com", "choice-team");
        directory.setAiChoice(accountId, AiChoice.NO_AI, "2026-12-23");
        directory.setFeedbackDeliveryEnabled(accountId, false);
        for (var identity : List.of(github, gitlab, slack)) {
            var resolved = identityQuery.resolveAccountId(
                    identity.getServerId(), identity.getProviderUserKey(), identity.getProviderTeamId());
            assertThat(resolved).contains(accountId);
            long developerId = resolved.orElseThrow();
            assertThat(aiPreferences.forDeveloper(developerId).permitsAi()).isFalse();
            assertThat(preferences.practiceFeedbackDeliveryEnabled(developerId)).isFalse();
        }
        var saved = accountReads.find(accountId).orElseThrow();
        assertThat(saved.aiChoice()).isEqualTo(AiChoice.NO_AI);
        assertThat(saved.aiChoiceAt()).isNotNull();
        assertThat(Objects.requireNonNull(exports.choice(accountId)).wordingVersion())
                .isEqualTo("2026-12-23");
        directory.setAiChoice(accountId, AiChoice.IN_HOUSE_ONLY, "2026-12-23");
        directory.setFeedbackDeliveryEnabled(accountId, true);
        assertThat(aiPreferences.forDeveloper(accountId).choice()).isEqualTo(AiChoice.IN_HOUSE_ONLY);
        assertThat(preferences.practiceFeedbackDeliveryEnabled(accountId)).isTrue();
        directory.setAiChoice(accountId, null, "2026-12-23");
        assertThat(accountReads.find(accountId).orElseThrow().aiChoice()).isNull();
        assertThat(accountReads.find(accountId).orElseThrow().aiChoiceAt()).isNull();
        assertThat(exports.choice(accountId)).isNull();
    }

    /** #7445: a restore repeats only a choice that permits less, so only that choice is a privacy fact. */
    @Test
    void shouldRecordAPrivacyFactOnlyWhenAChoicePermitsLess() {
        long narrowed = accountId("Narrowing developer");
        directory.setAiChoice(narrowed, AiChoice.CLOUD, "2026-12-23");
        assertThat(narrowings(narrowed))
                .as("a first answer that rules nothing out")
                .isEmpty();

        directory.setAiChoice(narrowed, AiChoice.IN_HOUSE_ONLY, "2026-12-23");
        directory.setAiChoice(narrowed, AiChoice.NO_AI, "2026-12-23");
        directory.setAiChoice(narrowed, AiChoice.NO_AI, "2026-12-23");
        directory.setAiChoice(narrowed, AiChoice.CLOUD, "2026-12-23");
        assertThat(narrowings(narrowed)).containsExactly("IN_HOUSE_ONLY", "NO_AI");

        long refusing = accountId("Developer who first answers No AI");
        directory.setAiChoice(refusing, AiChoice.NO_AI, "2026-12-23");
        assertThat(narrowings(refusing)).containsExactly("NO_AI");

        long inHouse = accountId("Developer who first answers In-house");
        directory.setAiChoice(inHouse, AiChoice.IN_HOUSE_ONLY, "2026-12-23");
        assertThat(narrowings(inHouse))
                .as("a board review of an account without an answer can use any model")
                .containsExactly("IN_HOUSE_ONLY");
    }

    /** A recovery keeps the later of two answers. */
    @Test
    void shouldStoreEachAnswerAfterTheOneBeforeItWhenTheClockStepsBack() {
        long account = accountId("Developer of a server whose clock steps back");
        directory.setAiChoice(account, AiChoice.CLOUD, "2026-12-23");
        Instant ahead = Instant.now().plus(1, ChronoUnit.HOURS).truncatedTo(ChronoUnit.MICROS);
        jdbc.update("UPDATE account SET ai_choice_at = ? WHERE id = ?", Timestamp.from(ahead), account);

        directory.setAiChoice(account, AiChoice.IN_HOUSE_ONLY, "2026-12-23");
        directory.setAiChoice(account, AiChoice.NO_AI, "2026-12-23");

        Instant first = ahead.plus(1, ChronoUnit.MICROS);
        Instant last = ahead.plus(2, ChronoUnit.MICROS);
        assertThat(accountReads.find(account).orElseThrow().aiChoiceAt()).isEqualTo(last);
        assertThat(jdbc.queryForList("""
                SELECT refs->>'decidedAt' FROM privacy_journal
                WHERE kind = 'AI_CHOICE_NARROWED' AND (refs->>'accountId')::bigint = ? ORDER BY id
                """, String.class, account)).containsExactly(first.toString(), last.toString());
    }

    private long accountId(String name) {
        return Objects.requireNonNull(accounts.saveAndFlush(new Account(name)).getId());
    }

    private List<@Nullable String> narrowings(long accountId) {
        return jdbc.queryForList("""
                SELECT refs->>'choice' FROM privacy_journal
                WHERE kind = 'AI_CHOICE_NARROWED' AND (refs->>'accountId')::bigint = ? ORDER BY id
                """, String.class, accountId);
    }

    private Identity identity(Account account, IdentityProviderType type, String origin, String team) {
        var provider = providers
                .findByTypeAndServerUrl(type, origin)
                .orElseGet(() -> providers.saveAndFlush(new IdentityProvider(type, origin)));
        var identity = new Identity();
        identity.setAccount(account);
        identity.setServerId(Objects.requireNonNull(provider.getId()));
        identity.setProviderUserKey(UUID.randomUUID().toString());
        identity.setProviderTeamId(team);
        identity.setLinkedVia(Identity.LinkedVia.MANUAL);
        return identities.saveAndFlush(identity);
    }
}
