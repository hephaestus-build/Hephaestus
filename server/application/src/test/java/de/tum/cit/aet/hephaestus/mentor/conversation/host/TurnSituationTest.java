package de.tum.cit.aet.hephaestus.mentor.conversation.host;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.auth.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.auth.spi.AccountDirectory;
import de.tum.cit.aet.hephaestus.accounts.auth.spi.AccountIdentityQuery;
import de.tum.cit.aet.hephaestus.accounts.auth.spi.GitProviderRegistry;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderLookup;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.agentruns.conversation.turn.ConversationTurnAdmission;
import de.tum.cit.aet.hephaestus.agentruns.run.model.ModelTarget;
import de.tum.cit.aet.hephaestus.agentruns.run.model.RunModelRoutes;
import de.tum.cit.aet.hephaestus.agentruns.usage.UsageFundingSource;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationAnchors;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationBasis;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationSituation;
import de.tum.cit.aet.hephaestus.mentor.conversation.sandbox.TurnAttempt;
import de.tum.cit.aet.hephaestus.mentor.memory.GoalForAnswer;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.Mock;

class TurnSituationTest extends BaseUnitTest {

    private static final ZoneId BERLIN = ZoneId.of("Europe/Berlin");
    private static final ConversationTurnAdmission.Route MODEL = new ConversationTurnAdmission.Route(
            "openai-completions", "https://llm.example", UsageFundingSource.INSTANCE, 3L, 4L);
    private static final ModelTarget TARGET = new ModelTarget(UsageFundingSource.INSTANCE, 3L, 4L, 1L);

    @Mock
    ConversationSituation situations;

    @Mock
    AccountDirectory accounts;

    @Mock
    AccountIdentityQuery identities;

    @Mock
    GitProviderRegistry profiles;

    @Mock
    IdentityProviderLookup providers;

    @Mock
    ConversationAnchors attachments;

    @Mock
    RunModelRoutes routes;

    @Mock
    TurnGoal goals;

    @Test
    void shouldNameTheDevelopersAccountsAndTheCalendarDaysInTheirZoneInsideTheSituation() {
        // Wednesday 23:30 UTC is already Thursday in Berlin.
        Clock clock = Clock.fixed(Instant.parse("2026-10-07T23:30:00Z"), ZoneOffset.UTC);
        TurnSituation situation = new TurnSituation(
                situations, accounts, identities, profiles, providers, clock, attachments, routes, goals);
        TurnAttempt turn = turn();
        when(situations.render(1L, turn.turnId(), BERLIN)).thenReturn("<situation>\nWorkspace facts.\n</situation>");
        IdentityProviderLookup.Provider gitLab = provider(10L, IdentityProviderType.GITLAB);
        IdentityProviderLookup.Provider slack = provider(20L, IdentityProviderType.SLACK);
        when(accounts.find(5L))
                .thenReturn(Optional.of(
                        new AccountDirectory.AccountView(5L, Account.Status.ACTIVE, "Ada Lovelace", null, null, true)));
        AccountIdentityQuery.IdentityView gitLabLink = new AccountIdentityQuery.IdentityView(1L, 10L, "77", "");
        AccountIdentityQuery.IdentityView slackLink = new AccountIdentityQuery.IdentityView(2L, 20L, "U77", "T1");
        when(identities.activeLinksForAccount(5L)).thenReturn(List.of(gitLabLink, slackLink));
        when(profiles.profiles(List.of(key(gitLabLink), key(slackLink))))
                .thenReturn(Map.of(key(gitLabLink), profile("ada"), key(slackLink), profile("ada.l")));
        when(providers.findById(10L)).thenReturn(Optional.of(gitLab));
        when(providers.findById(20L)).thenReturn(Optional.of(slack));

        String rendered = situation.render(turn, BERLIN, MODEL, Optional.empty(), List.of());

        assertThat(rendered).startsWith("<situation>\nWorkspace facts.\n").endsWith("</situation>");
        assertThat(rendered)
                .contains("You are talking to Ada Lovelace. Their accounts: GitLab `ada`, Slack `ada.l`.")
                .contains("`byYou: true`")
                .contains("Calendar in Europe/Berlin (+02:00)")
                .contains("today is Thu 2026-10-08, yesterday was Wed 2026-10-07")
                .contains("This week runs Mon 2026-10-05 to Sun 2026-10-11")
                .contains("last week ran Mon 2026-09-28 to Sun 2026-10-04");
    }

    @Test
    void shouldDescribeTheSlackFolderWithoutReadingTheDevelopersIdentityOrAttachments() {
        Clock clock = Clock.fixed(Instant.parse("2026-10-12T08:00:00Z"), ZoneOffset.UTC);
        TurnSituation situation = new TurnSituation(
                situations, accounts, identities, profiles, providers, clock, attachments, routes, goals);
        TurnAttempt turn = turn();
        when(situations.render(1L, turn.turnId(), BERLIN)).thenReturn("<situation>\n</situation>");

        assertThat(situation.restricted(turn, BERLIN))
                .contains("In Slack, the folder holds only the workspace's practice catalog and name.")
                .contains("today is Mon 2026-10-12")
                .doesNotContain("Personal context is")
                .endsWith("</situation>");
        verifyNoInteractions(accounts, identities, profiles, providers, attachments, routes);
    }

    @Test
    void shouldStillGiveTheCalendarWhenTheDeveloperIsUnknown() {
        Clock clock = Clock.fixed(Instant.parse("2026-10-12T08:00:00Z"), ZoneOffset.UTC);
        TurnSituation situation = new TurnSituation(
                situations, accounts, identities, profiles, providers, clock, attachments, routes, goals);
        TurnAttempt turn = turn();
        when(situations.render(1L, turn.turnId(), BERLIN)).thenReturn("<situation>\n</situation>");
        when(accounts.find(5L)).thenReturn(Optional.empty());

        String rendered = situation.render(turn, BERLIN, MODEL, Optional.empty(), List.of());

        assertThat(rendered).doesNotContain("You are talking to").contains("today is Mon 2026-10-12");
    }

    @Test
    void shouldPutTheAttachmentsCheckedAtThisBuildInsideTheSituation() {
        Clock clock = Clock.fixed(Instant.parse("2026-10-12T08:00:00Z"), ZoneOffset.UTC);
        TurnSituation situation = new TurnSituation(
                situations, accounts, identities, profiles, providers, clock, attachments, routes, goals);
        TurnAttempt turn = turn();
        when(situations.render(1L, turn.turnId(), BERLIN)).thenReturn("<situation>\n</situation>");
        when(accounts.find(5L)).thenReturn(Optional.empty());
        when(routes.isTeamModel(1L, TARGET)).thenReturn(true);
        when(attachments.situation(1L, turn.turnId(), 5L, true, List.of()))
                .thenReturn(Optional.of("<attached>[]</attached>\n"));

        String rendered = situation.render(turn, BERLIN, MODEL, Optional.empty(), List.of());

        assertThat(rendered).contains("<attached>[]</attached>\n</situation>");
    }

    /** The admitted model decides: an attempt on another model than the course's gets no team content. */
    @Test
    void shouldCheckTheAttachmentsAgainstTheModelTheAttemptWasAdmittedWith() {
        Clock clock = Clock.fixed(Instant.parse("2026-10-12T08:00:00Z"), ZoneOffset.UTC);
        TurnSituation situation = new TurnSituation(
                situations, accounts, identities, profiles, providers, clock, attachments, routes, goals);
        TurnAttempt turn = turn();
        when(situations.render(1L, turn.turnId(), BERLIN)).thenReturn("<situation>\n</situation>");
        when(accounts.find(5L)).thenReturn(Optional.empty());
        when(routes.isTeamModel(1L, TARGET)).thenReturn(false);
        when(attachments.situation(1L, turn.turnId(), 5L, false, List.of()))
                .thenReturn(Optional.of("<attached>[{\"available\":false}]</attached>\n"));

        assertThat(situation.render(turn, BERLIN, MODEL, Optional.empty(), List.of()))
                .contains("\"available\":false");
    }

    @Test
    void shouldGiveTheCurrentGoalInTheirWordsAndNameItAsASource() {
        UUID goal = UUID.randomUUID();
        List<ConversationBasis.Source> sources = new ArrayList<>();

        String rendered =
                renderWithGoal(Optional.of(new GoalForAnswer(goal, "Explain things\nso that others follow")), sources);

        assertThat(rendered)
                .contains(
                        "Their saved goal, in their own words: \"Explain things so that others follow\". Let it steer");
        assertThat(sources).containsExactly(ConversationBasis.Source.goal(goal));
    }

    @Test
    void shouldSayThatNoGoalIsInUseAndNameNoSourceWithoutOne() {
        List<ConversationBasis.Source> sources = new ArrayList<>();

        assertThat(renderWithGoal(Optional.empty(), sources)).contains("No saved goal is in use here now.\n");
        assertThat(sources).isEmpty();
    }

    private String renderWithGoal(Optional<GoalForAnswer> goal, List<ConversationBasis.Source> sources) {
        Clock clock = Clock.fixed(Instant.parse("2026-10-12T08:00:00Z"), ZoneOffset.UTC);
        TurnSituation situation = new TurnSituation(
                situations, accounts, identities, profiles, providers, clock, attachments, routes, goals);
        TurnAttempt turn = turn();
        when(situations.render(1L, turn.turnId(), BERLIN)).thenReturn("<situation>\n</situation>");
        return situation.render(turn, BERLIN, MODEL, goal, sources);
    }

    private static TurnAttempt turn() {
        return new TurnAttempt(UUID.randomUUID(), 1L, 5L, UUID.randomUUID(), 1, UUID.randomUUID());
    }

    private static IdentityProviderLookup.Provider provider(long id, IdentityProviderType type) {
        return new IdentityProviderLookup.Provider(
                id, type, "https://" + type.name().toLowerCase(Locale.ROOT));
    }

    private static GitProviderRegistry.IdentityKey key(AccountIdentityQuery.IdentityView link) {
        return new GitProviderRegistry.IdentityKey(link.providerId(), link.providerUserKey(), link.providerTeamId());
    }

    private static GitProviderRegistry.IdentityProfile profile(String login) {
        return new GitProviderRegistry.IdentityProfile(login, "Ada Lovelace", null, null);
    }
}
