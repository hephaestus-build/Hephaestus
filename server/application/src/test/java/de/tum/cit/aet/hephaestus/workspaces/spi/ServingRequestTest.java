package de.tum.cit.aet.hephaestus.workspaces.spi;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import de.tum.cit.aet.hephaestus.accounts.auth.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.AiChoice;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceKind;
import de.tum.cit.aet.hephaestus.workspaces.spi.ServingRequest.Audience;
import de.tum.cit.aet.hephaestus.workspaces.spi.ServingRequest.Belonging;
import de.tum.cit.aet.hephaestus.workspaces.spi.ServingRequest.Nobody;
import de.tum.cit.aet.hephaestus.workspaces.spi.ServingRequest.People;
import de.tum.cit.aet.hephaestus.workspaces.spi.ServingRequest.Person;
import de.tum.cit.aet.hephaestus.workspaces.spi.ServingRequest.Space;
import de.tum.cit.aet.hephaestus.workspaces.spi.ServingRequest.SpaceState;
import de.tum.cit.aet.hephaestus.workspaces.spi.ServingRequest.Team;
import de.tum.cit.aet.hephaestus.workspaces.spi.ServingRequest.TeamMember;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvFileSource;

class ServingRequestTest extends BaseUnitTest {
    private static final Instant REQUESTED = Instant.parse("2026-12-01T10:00:00Z");
    private static final Belonging MEMBER = new Belonging(true, null);
    private static final Belonging OUTSIDE = new Belonging(false, null);
    private static final Belonging LEFT_BEFORE = new Belonging(true, REQUESTED.minusNanos(1));
    private static final Belonging LEFT_AT_REQUEST = new Belonging(true, REQUESTED);
    private static final Belonging LEFT_SINCE = new Belonging(true, REQUESTED.plusSeconds(60));
    private static final List<Belonging> BELONGINGS =
            List.of(MEMBER, OUTSIDE, LEFT_BEFORE, LEFT_AT_REQUEST, LEFT_SINCE);
    private static final Person PLAIN = new Person(1, Account.Status.ACTIVE, MEMBER, false, AiChoice.CLOUD, false);

    @ParameterizedTest(name = "{0} {1}: {6}")
    @CsvFileSource(resources = "/workspaces/serving-cases.tsv", delimiter = '\t', numLinesToSkip = 1, nullValues = "-")
    void shouldAnswerEachCase(
            String id,
            String name,
            WorkspaceKind kind,
            SpaceState state,
            @Nullable String off,
            String audience,
            String uses,
            @Nullable String people,
            String answer,
            @Nullable String reason,
            @Nullable String models) {
        var space = new Space(kind, state, !"practices".equals(off), !"team_mentor".equals(off), "held".equals(off));
        for (var part : uses.split(",", -1)) {
            var use = ServingUse.valueOf(part);
            if (answer.equals("ERROR")) {
                assertThatIllegalArgumentException()
                        .isThrownBy(() -> new ServingRequest(space, audience(audience, use, people), use, REQUESTED));
                continue;
            }
            assertThat(new ServingRequest(space, audience(audience, use, people), use, REQUESTED).answer())
                    .as(part)
                    .isEqualTo(expected(answer, reason, models, people));
            // The rule asks for No AI before it asks the scope. Others ask the scope alone.
            if ("NO_AI".equals(reason))
                assertThat(use.scope(kind).models(AiChoice.NO_AI)).as(part).isEmpty();
        }
    }

    /** A team question needs a team, so a case for any use asks it for a member of the team. */
    private static Audience audience(String audience, ServingUse use, @Nullable String people) {
        if (audience.equals("nobody")) return new Nobody();
        var cells = people == null ? List.<String>of() : List.of(people.split("; ", -1));
        if (use == ServingUse.TEAM_QUESTION) {
            var cell = cells.getFirst();
            var team = cell.contains("outside_team") ? OUTSIDE : cell.contains("left_team_since") ? LEFT_SINCE : MEMBER;
            return new Team(new TeamMember(person(1, cell), team));
        }
        if (audience.equals("team")) return new Team(null);
        var named = new ArrayList<Person>();
        for (var cell : cells) named.add(person(named.size() + 1, cell));
        return new People(named);
    }

    private static Person person(long id, String cell) {
        var facts = List.of(cell.split(" ", -1));
        return new Person(
                id,
                Account.Status.valueOf(facts.get(0)),
                switch (facts.get(1)) {
                    case "member" -> MEMBER;
                    case "outside" -> OUTSIDE;
                    case "left_before" -> LEFT_BEFORE;
                    case "left_at_request" -> LEFT_AT_REQUEST;
                    case "left_since" -> LEFT_SINCE;
                    default -> throw new IllegalArgumentException(cell);
                },
                facts.contains("hidden"),
                facts.get(2).equals("no_choice") ? null : AiChoice.valueOf(facts.get(2)),
                facts.contains("held"));
    }

    private static ServingAnswer expected(
            String answer, @Nullable String reason, @Nullable String models, @Nullable String people) {
        if (answer.equals("GO")) {
            if (models == null) throw new IllegalArgumentException("A case that goes on names its models");
            var kinds = models.equals("any") ? DataHandlingTier.values() : tiers(models);
            return new ServingAnswer.Go(Set.of(kinds));
        }
        if (reason == null) throw new IllegalArgumentException("A case that does not go on has a reason");
        if (answer.equals("WAIT")) return new ServingAnswer.Wait(ServingAnswer.WaitReason.valueOf(reason));
        if (!answer.equals("PRIVATE_END")) return new ServingAnswer.Ended(ServingAnswer.EndReason.valueOf(reason));
        // Of two people, the reason is about the second.
        return new ServingAnswer.PrivateEnd(
                ServingAnswer.PrivateReason.valueOf(reason), Set.of(people != null && people.contains("; ") ? 2L : 1L));
    }

    private static DataHandlingTier[] tiers(String names) {
        return Arrays.stream(names.split(",", -1))
                .map(DataHandlingTier::valueOf)
                .toArray(DataHandlingTier[]::new);
    }

    @Test
    void shouldAnswerEveryRequestAndNeverGoAgainstNoAiABlockARemovalOrAPause() {
        for (var space : spaces()) {
            for (var use : ServingUse.values()) {
                for (var audience : audiences(space, use)) {
                    var request = new ServingRequest(space, audience, use, REQUESTED);
                    if (request.answer() instanceof ServingAnswer.Go(var models)) {
                        var people = named(audience);
                        var shown = request + " for "
                                + people.stream().map(ServingRequestTest::facts).toList();
                        assertThat(space.state()).as(shown).isEqualTo(SpaceState.ACTIVE);
                        assertThat(space.heldNow()).as(shown).isFalse();
                        assertThat(people)
                                .as(shown)
                                .noneMatch(person -> person.aiChoice() == AiChoice.NO_AI
                                        || person.heldNow()
                                        || person.account() == Account.Status.BLOCKED
                                        || person.account() == Account.Status.DELETING
                                        || person.account() == Account.Status.DELETED);
                        if (use != ServingUse.WROTE_IN)
                            assertThat(people)
                                    .as(shown)
                                    .allMatch(person -> person.workspace().now());
                        if (space.kind() == WorkspaceKind.PERSONAL
                                || use == ServingUse.PERSONAL_QUESTION
                                || use == ServingUse.TEAM_QUESTION)
                            assertThat(models).as(shown).doesNotContain(DataHandlingTier.UNDECLARED);
                    }
                }
            }
        }
    }

    @Test
    void shouldAnswerAStartedReviewAsItsStartWithoutAskingWhetherThePersonIsHidden() {
        for (var space : spaces()) {
            for (var audience : audiences(space, ServingUse.STARTED_REVIEW)) {
                var shown = audience instanceof People(var people)
                        ? new People(List.of(shown(people.getFirst())))
                        : audience;
                assertThat(new ServingRequest(space, audience, ServingUse.STARTED_REVIEW, REQUESTED).answer())
                        .isEqualTo(new ServingRequest(space, shown, ServingUse.REVIEW, REQUESTED).answer());
            }
        }
    }

    private static Person shown(Person person) {
        return new Person(
                person.accountId(), person.account(), person.workspace(), false, person.aiChoice(), person.heldNow());
    }

    /** The added people differ from a plain member in one fact each, which is enough because the rule reads each alone. */
    @Test
    void shouldNeverWeakenAnAnswerWhenAPersonIsAdded() {
        var added = persons(2).filter(person -> factsUnlikePlain(person) <= 1).toList();
        for (var space : spaces()) {
            for (var use : List.of(ServingUse.REVIEW, ServingUse.PERSONAL_QUESTION)) {
                for (var first : persons().toList()) {
                    var before = new ServingRequest(space, new People(List.of(first)), use, REQUESTED).answer();
                    for (var second : added) {
                        var after = new ServingRequest(space, new People(List.of(first, second)), use, REQUESTED);
                        if (!atLeastAsStrict(after.answer(), before))
                            throw new AssertionError("%s, then %s: %s after %s"
                                    .formatted(facts(first), facts(second), after.answer(), before));
                    }
                }
            }
        }
    }

    private static boolean atLeastAsStrict(ServingAnswer after, ServingAnswer before) {
        return switch (before) {
            case ServingAnswer.End _ -> after instanceof ServingAnswer.End;
            case ServingAnswer.Wait _ -> !(after instanceof ServingAnswer.Go);
            case ServingAnswer.Go(var models) ->
                !(after instanceof ServingAnswer.Go(var fewer)) || models.containsAll(fewer);
        };
    }

    @Test
    void shouldRefuseAnAudienceThatCannotHaveTheUse() {
        var team = new Space(WorkspaceKind.TEAM, SpaceState.ACTIVE, true, true, false);
        var personal = new Space(WorkspaceKind.PERSONAL, SpaceState.ACTIVE, true, true, false);
        var asker = new Team(new TeamMember(PLAIN, MEMBER));
        assertRefused(team, new Nobody(), ServingUse.PERSONAL_QUESTION);
        assertRefused(team, new Nobody(), ServingUse.WROTE_IN);
        assertRefused(team, new People(List.of(PLAIN)), ServingUse.TEAM_QUESTION);
        assertRefused(team, new People(List.of(PLAIN, PLAIN)), ServingUse.WROTE_IN);
        assertRefused(team, new Team(null), ServingUse.TEAM_QUESTION);
        assertRefused(team, asker, ServingUse.REVIEW);
        assertRefused(personal, new Team(null), ServingUse.REVIEW);
        assertRefused(personal, asker, ServingUse.TEAM_QUESTION);
    }

    private static void assertRefused(Space space, Audience audience, ServingUse use) {
        assertThatIllegalArgumentException().isThrownBy(() -> new ServingRequest(space, audience, use, REQUESTED));
    }

    @Test
    void shouldKeepNoAiOutOfEveryLineThatPrintsTheRequestOrTheAnswer() {
        var person = new Person(1, Account.Status.ACTIVE, MEMBER, false, AiChoice.NO_AI, false);
        var space = new Space(WorkspaceKind.TEAM, SpaceState.ACTIVE, true, true, false);
        var request = new ServingRequest(space, new People(List.of(person)), ServingUse.REVIEW, REQUESTED);

        assertThat(request.answer())
                .isInstanceOf(ServingAnswer.PrivateEnd.class)
                .hasToString("PrivateEnd");
        assertThat(request.toString()).doesNotContain("NO_AI", "accountId");
    }

    private static List<Space> spaces() {
        var spaces = new ArrayList<Space>();
        for (var kind : WorkspaceKind.values())
            for (var state : SpaceState.values())
                for (var practices : List.of(true, false))
                    for (var teamMentor : List.of(true, false))
                        for (var held : List.of(true, false))
                            spaces.add(new Space(kind, state, practices, teamMentor, held));
        return spaces;
    }

    private static List<? extends Audience> audiences(Space space, ServingUse use) {
        if (use == ServingUse.TEAM_QUESTION) {
            if (space.kind() == WorkspaceKind.PERSONAL) return List.of();
            return persons()
                    .flatMap(asker -> BELONGINGS.stream().map(team -> new Team(new TeamMember(asker, team))))
                    .toList();
        }
        var audiences = persons()
                .<Audience>map(person -> new People(List.of(person)))
                .collect(Collectors.toCollection(ArrayList::new));
        if (use.isReview()) {
            audiences.add(new Nobody());
            if (space.kind() == WorkspaceKind.TEAM) audiences.add(new Team(null));
        }
        return audiences;
    }

    private static Collection<Person> named(Audience audience) {
        return switch (audience) {
            case Nobody _ -> List.of();
            case People(var people) -> people;
            case Team(var asker) -> asker == null ? List.of() : List.of(asker.person());
        };
    }

    private static Stream<Person> persons() {
        return persons(1);
    }

    private static Stream<Person> persons(long id) {
        var choices = Arrays.asList(null, AiChoice.NO_AI, AiChoice.IN_HOUSE_ONLY, AiChoice.CLOUD);
        var persons = new ArrayList<Person>();
        for (var account : Account.Status.values())
            for (var belonging : BELONGINGS)
                for (var hidden : List.of(true, false))
                    for (var choice : choices)
                        for (var held : List.of(true, false))
                            persons.add(new Person(id, account, belonging, hidden, choice, held));
        return persons.stream();
    }

    private static long factsUnlikePlain(Person person) {
        return Stream.of(
                        person.account() != PLAIN.account(),
                        !person.workspace().equals(PLAIN.workspace()),
                        person.hidden(),
                        person.aiChoice() != PLAIN.aiChoice(),
                        person.heldNow())
                .filter(unlike -> unlike)
                .count();
    }

    private static List<@Nullable Object> facts(Person person) {
        return Arrays.asList(
                person.account(), person.workspace(), person.hidden(), person.aiChoice(), person.heldNow());
    }
}
