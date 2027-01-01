package de.tum.cit.aet.hephaestus.accounts.privacy;

import static de.tum.cit.aet.hephaestus.accounts.auth.oauth.VerifiedAccountClaimFixture.verifiedClaim;
import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.auth.PeopleRegistryService;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.AiChoice;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.Identity;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.IdentityRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonAiChoices;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonCopyIdentity;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataCopyRecorder;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmCaptureConsent;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

/** Whether somebody among the people of a copy refuses AI, by the account that their identity is linked to. */
class LinkedPersonAiChoicesIntegrationTest extends BaseIntegrationTest {
    /** The servers and the person of this test alone: the rows of other tests stay. */
    private final String unique = UUID.randomUUID().toString();

    private final String gitLabUrl = "https://gitlab-" + unique + ".example.test";
    private final String outlineUrl = "https://outline-" + unique + ".example.test";
    private final String movedUrl = "https://outline-moved-" + unique + ".example.test";

    @Autowired
    private PersonAiChoices choices;

    @Autowired
    private ScmCaptureConsent capture;

    @Autowired
    private PersonDataCopyRecorder recorder;

    @Autowired
    private PeopleRegistryService people;

    @Autowired
    private AccountRepository accounts;

    @Autowired
    private IdentityRepository identities;

    @Autowired
    private IdentityProviderRepository providers;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate fixtureRows;

    private final String subject = "7" + Math.abs(UUID.randomUUID().getMostSignificantBits() % 1_000_000);

    private enum Case {
        NO_ACCOUNT(false),
        UNCLAIMED_ACCOUNT(false),
        NO_CHOICE(false),
        ANOTHER_CHOICE(false),
        NO_AI(true),
        NO_AI_BEHIND_A_DISABLED_LINK(true),
        JOINED_AN_ACCOUNT_WITH_AN_OLDER_NO_AI(true),
        LINKED_TO_TWO_ACCOUNTS(true),
        BLOCKED(false),
        BLOCKED_WITH_NO_AI(true),
        ERASED(true),
        ERASED_BY_ANOTHER_IDENTITY(true),
        ACCOUNT_BEING_DELETED(true);

        private final boolean refuses;

        Case(boolean refuses) {
            this.refuses = refuses;
        }
    }

    /** The capture decides person by person and this decides at once: a person whom only one refuses is a fault. */
    @ParameterizedTest
    @EnumSource(Case.class)
    void shouldDecideAsTheCaptureDoes(Case given) {
        long provider = provider(IdentityProviderType.GITLAB, gitLabUrl);
        arrange(given, provider);
        var words = new ScmCaptureConsent.Contributor(new PersonIdentity(provider, subject, null), gitLab(gitLabUrl));

        assertThat(capture.admits(words)).as("the capture reads the words").isEqualTo(!given.refuses);
        assertThat(choices.anyRefusesAi(List.of(words.copy()))).isEqualTo(given.refuses);
        assertThat(choices.permittedWriters(List.of(words.copy())).contains(words.copy()))
                .isEqualTo(!given.refuses && given != Case.BLOCKED);
    }

    private void arrange(Case given, long provider) {
        switch (given) {
            case NO_ACCOUNT -> {}
            case UNCLAIMED_ACCOUNT -> people.ensureHuman(new PersonIdentity(provider, subject, null), "Writer");
            case NO_CHOICE -> linked(provider, null, null);
            case ANOTHER_CHOICE -> linked(provider, null, AiChoice.CLOUD);
            case NO_AI -> linked(provider, null, AiChoice.NO_AI);
            case NO_AI_BEHIND_A_DISABLED_LINK -> {
                var link = linked(provider, null, AiChoice.NO_AI);
                link.setDisabledAt(Instant.parse("2026-01-02T00:00:00Z"));
                identities.saveAndFlush(link);
            }
            case JOINED_AN_ACCOUNT_WITH_AN_OLDER_NO_AI -> joined(provider);
            case LINKED_TO_TWO_ACCOUNTS -> {
                linked(provider, null, null);
                linked(provider(IdentityProviderType.GITLAB, gitLabUrl + ":443/"), null, null);
            }
            case BLOCKED -> status(linked(provider, null, null), Account.Status.BLOCKED);
            case BLOCKED_WITH_NO_AI -> status(linked(provider, null, AiChoice.NO_AI), Account.Status.BLOCKED);
            case ERASED -> TeamPersonAddresses.restrict(jdbc, new PersonIdentity(provider, subject, null));
            case ERASED_BY_ANOTHER_IDENTITY -> {
                var other = linked(provider(IdentityProviderType.GITHUB, "https://github.com"), null, null);
                link(other.getAccount(), provider, null);
                TeamPersonAddresses.restrict(jdbc, new PersonIdentity(other.getProviderId(), subject, null));
            }
            case ACCOUNT_BEING_DELETED -> status(linked(provider, null, null), Account.Status.DELETING);
        }
    }

    /** The choice can be older than the copy: an identity can join an account that refused AI before. */
    private void joined(long provider) {
        var signIn = new PersonIdentity(provider(IdentityProviderType.GITHUB, "https://github.com"), subject, null);
        var writer = new PersonIdentity(provider, subject, null);
        long claimed = people.ensureHuman(signIn, "Claimed").requireAccountId();
        people.claim(signIn);
        long unclaimed = people.ensureHuman(writer, "Writer").requireAccountId();
        var account = accounts.findById(claimed).orElseThrow();
        account.setAiChoice(AiChoice.NO_AI);
        account.setAiChoiceAt(Instant.parse("2026-01-01T00:00:00Z"));
        accounts.saveAndFlush(account);
        assertThat(choices.anyRefusesAi(List.of(gitLab(gitLabUrl)))).isFalse();
        people.absorbUnclaimed(verifiedClaim(claimed, unclaimed, writer));
    }

    private void status(Identity link, Account.Status status) {
        fixtureRows.update(
                "UPDATE account SET status=? WHERE id=?",
                status.name(),
                link.getAccount().getId());
    }

    /** Else a review that a check sent back would come back with the same words, and the check would refuse it again. */
    @ParameterizedTest
    @EnumSource(
            value = IdentityProviderType.class,
            names = {"GITHUB", "GITLAB"})
    void shouldFindNoWriterOfANewCaptureThatItRefuses(IdentityProviderType type) {
        String url = type == IdentityProviderType.GITHUB ? "https://github.com" : gitLabUrl;
        long provider = provider(type, url);
        var words = new ScmCaptureConsent.Contributor(
                new PersonIdentity(provider, subject, null), new PersonCopyIdentity(type.name(), url, subject, null));
        var before = writersOfACapture(words);
        assertThat(before).containsExactly(words.copy());
        assertThat(choices.anyRefusesAi(before)).isFalse();

        linked(provider, null, AiChoice.NO_AI);

        assertThat(choices.anyRefusesAi(before)).isTrue();
        assertThat(writersOfACapture(words)).isEmpty();
    }

    private List<PersonCopyIdentity> writersOfACapture(ScmCaptureConsent.Contributor words) {
        try (var copied = recorder.begin()) {
            capture.admits(words);
            return copied.writers();
        }
    }

    @Test
    void shouldRefuseNothingForNobody() {
        assertThat(choices.anyRefusesAi(List.of())).isFalse();
    }

    /** One person among many decides, however the address of their provider is written. */
    @Test
    void shouldFindOnePersonAmongManyByTheExactProviderAndSubject() {
        linked(
                provider(IdentityProviderType.GITLAB, "HTTPS://GitLab-" + unique + ".Example.test:443/"),
                null,
                AiChoice.NO_AI);
        var other = new PersonCopyIdentity("GITLAB", gitLabUrl, subject + "0", null);
        var otherServer = gitLab("https://other-gitlab.example.test");
        var otherProvider = new PersonCopyIdentity("GITHUB", gitLabUrl, subject, null);

        assertThat(choices.anyRefusesAi(List.of(other, gitLab(gitLabUrl)))).isTrue();
        assertThat(choices.anyRefusesAi(List.of(other, otherServer, otherProvider)))
                .isFalse();
    }

    @Test
    void shouldKeepTheTeamsOfOneSlackProviderApart() {
        linked(provider(IdentityProviderType.SLACK, "https://slack.com"), "T1", AiChoice.NO_AI);

        assertThat(choices.anyRefusesAi(List.of(new PersonCopyIdentity("SLACK", "https://slack.com", subject, "T1"))))
                .isTrue();
        assertThat(choices.anyRefusesAi(List.of(new PersonCopyIdentity("SLACK", "https://slack.com", subject, "T2"))))
                .isFalse();
    }

    /** An Outline team that moved keeps its people. A copy that names no team asks each team at its own address. */
    @Test
    void shouldFindAnOutlinePersonAtEachAddressOfTheirTeam() {
        linked(provider(IdentityProviderType.OUTLINE, outlineUrl), "team-one", AiChoice.NO_AI);

        assertThat(choices.anyRefusesAi(List.of(outline(outlineUrl, "team-one"))))
                .isTrue();
        assertThat(choices.anyRefusesAi(List.of(outline(movedUrl, "team-one")))).isTrue();
        assertThat(choices.anyRefusesAi(List.of(outline(outlineUrl, null)))).isTrue();
        assertThat(choices.anyRefusesAi(List.of(outline(outlineUrl, "team-two"), outline(movedUrl, null))))
                .isFalse();
    }

    /** Another account's end says nothing about the person at this address. A restriction without a team counts for each. */
    @Test
    void shouldCountTheEndOfAnOutlinePersonOnlyAtItsOwnAddress() {
        long provider = provider(IdentityProviderType.OUTLINE, outlineUrl);
        status(linked(provider, "team-one", null), Account.Status.DELETING);

        assertThat(choices.anyRefusesAi(List.of(outline(outlineUrl, "team-one"))))
                .isTrue();
        assertThat(choices.anyRefusesAi(List.of(outline(movedUrl, "team-one")))).isFalse();
        assertThat(choices.anyRefusesAi(List.of(outline(outlineUrl, "team-two"))))
                .isFalse();

        TeamPersonAddresses.restrict(jdbc, new PersonIdentity(provider, subject, null));

        assertThat(choices.anyRefusesAi(List.of(outline(outlineUrl, "team-two"))))
                .isTrue();
        assertThat(choices.anyRefusesAi(List.of(outline(movedUrl, "team-two")))).isFalse();
    }

    @Test
    void shouldSeparateTheWritersOfOnePageByAccountTeamAndExactAddress() {
        long here = provider(IdentityProviderType.OUTLINE, outlineUrl);
        long there = provider(IdentityProviderType.OUTLINE, movedUrl);
        linked(here, "one", null);
        linked(there, "one", AiChoice.NO_AI);
        linked(here, "two", null);
        status(linked(there, "two", null), Account.Status.BLOCKED);
        var allowed = outline(outlineUrl, "two");
        var missing = outline("https://missing-" + unique + ".example.test", "two");
        var page = List.of(
                outline(outlineUrl, "one"), outline(movedUrl, "one"), allowed, outline(movedUrl, "two"), missing);
        assertThat(choices.permittedWriters(page)).containsExactly(allowed);
        assertThat(choices.permittedWriters(List.of(allowed))).containsExactly(allowed);
    }

    private PersonCopyIdentity gitLab(String origin) {
        return new PersonCopyIdentity("GITLAB", origin, subject, null);
    }

    private PersonCopyIdentity outline(String origin, @Nullable String team) {
        return new PersonCopyIdentity("OUTLINE", origin, subject, team);
    }

    private long provider(IdentityProviderType type, String url) {
        return Objects.requireNonNull(providers
                .findByTypeAndServerUrl(type, url)
                .orElseGet(() -> providers.saveAndFlush(new IdentityProvider(type, url)))
                .getId());
    }

    private Identity linked(long provider, @Nullable String team, @Nullable AiChoice choice) {
        var account = new Account("Writer");
        if (choice != null) {
            account.setAiChoice(choice);
            account.setAiChoiceAt(Instant.parse("2026-01-01T00:00:00Z"));
        }
        return link(accounts.saveAndFlush(account), provider, team);
    }

    private Identity link(Account account, long provider, @Nullable String team) {
        var link = new Identity();
        link.setAccount(account);
        link.setProviderId(provider);
        link.setProviderUserKey(subject);
        if (team != null) link.setProviderTeamId(team);
        return identities.saveAndFlush(link);
    }
}
