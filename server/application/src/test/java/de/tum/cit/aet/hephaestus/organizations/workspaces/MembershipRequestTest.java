package de.tum.cit.aet.hephaestus.organizations.workspaces;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.account.domain.Account;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Membership.RoleSource;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Membership.WorkspaceRole;
import de.tum.cit.aet.hephaestus.organizations.workspaces.MembershipRequest.Actor;
import de.tum.cit.aet.hephaestus.organizations.workspaces.MembershipRequest.Change;
import de.tum.cit.aet.hephaestus.organizations.workspaces.MembershipRequest.Owners;
import de.tum.cit.aet.hephaestus.organizations.workspaces.MembershipRequest.Place;
import de.tum.cit.aet.hephaestus.organizations.workspaces.MembershipRequest.Standing;
import de.tum.cit.aet.hephaestus.organizations.workspaces.MembershipRequest.Wish;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvFileSource;

class MembershipRequestTest extends BaseUnitTest {
    private static final long SELF = 1;
    private static final long OTHER = 2;

    @ParameterizedTest(name = "{0} {1}: {6}")
    @CsvFileSource(
            resources = "/workspaces/membership-cases.tsv",
            delimiter = '\t',
            numLinesToSkip = 1,
            nullValues = "-")
    void shouldAnswerEachCase(
            String id,
            String name,
            @Nullable String before,
            String wish,
            @Nullable String actor,
            @Nullable String activeOwners,
            String answer) {
        var request = new MembershipRequest(
                SELF, before == null ? null : place(before), wish(wish, actor(actor), owners(activeOwners)));

        assertThat(request.answer()).isEqualTo(answer(answer));
    }

    @Test
    void shouldKeepTheLastActiveOwnerWhateverIsAsked() {
        var owner = new Place(WorkspaceRole.OWNER, RoleSource.PERSON, Standing.CURRENT);
        for (var wish : everyWish(new Owners(List.of(SELF)))) {
            if (new MembershipRequest(SELF, owner, wish).answer() instanceof Change(var after, var _))
                assertThat(after).as(wish.toString()).isEqualTo(owner);
        }
    }

    @Test
    void shouldLetOnlyAPersonWhoManagesOwnersMakeOrUnmakeOne() {
        for (var place : everyPlace()) {
            for (var wish : everyWish(new Owners(List.of(SELF, OTHER)))) {
                var manages = switch (wish) {
                    case MembershipRequest.ChangeRole(var by, var _, var _) -> by.manages();
                    case MembershipRequest.FollowProvider(var by) -> by.manages();
                    case MembershipRequest.Remove(var by, var _) -> by.manages();
                    default -> null;
                };
                if (manages == null || manages.contains(WorkspaceRole.OWNER)) continue;
                if (new MembershipRequest(SELF, place, wish).answer() instanceof Change(var after, var _)) {
                    assertThat(place.role()).as("%s %s", place, wish).isNotEqualTo(WorkspaceRole.OWNER);
                    assertThat(after.role()).as("%s %s", place, wish).isNotEqualTo(WorkspaceRole.OWNER);
                }
            }
        }
    }

    @Test
    void shouldAnswerForAHiddenContributorWhoNeverJoinedAsForNobody() {
        var contributor = new Place(WorkspaceRole.MEMBER, RoleSource.PROVIDER, Standing.NEVER_JOINED);
        for (var owners : List.of(List.<Long>of(), List.of(OTHER))) {
            for (var wish : everyWish(new Owners(owners)))
                assertThat(new MembershipRequest(SELF, contributor, wish).answer())
                        .as(wish.toString())
                        .isEqualTo(new MembershipRequest(SELF, null, wish).answer());
        }
    }

    private static List<Place> everyPlace() {
        var places = new ArrayList<Place>();
        for (var role : WorkspaceRole.values())
            for (var source : RoleSource.values())
                for (var standing : Standing.values()) places.add(new Place(role, source, standing));
        return places;
    }

    private static List<Wish> everyWish(Owners owners) {
        var wishes = new ArrayList<Wish>();
        for (var manages : List.of("OWNER", "ADMIN", "NONE")) {
            for (var who : List.of("self", "other")) {
                var by = Objects.requireNonNull(actor(manages + " " + who));
                for (var role : WorkspaceRole.values()) wishes.add(new MembershipRequest.ChangeRole(by, owners, role));
                wishes.add(new MembershipRequest.FollowProvider(by));
                wishes.add(new MembershipRequest.Remove(by, owners));
            }
        }
        wishes.add(new MembershipRequest.Leave(owners));
        wishes.add(new MembershipRequest.JoinByLink());
        wishes.add(new MembershipRequest.DroppedByProvider());
        for (boolean yes : new boolean[] {true, false}) {
            wishes.add(new MembershipRequest.AppointOwner(owners, yes));
            wishes.add(new MembershipRequest.NamedByProvider(yes));
        }
        for (var role : WorkspaceRole.values()) {
            wishes.add(new MembershipRequest.Create(role));
            wishes.add(new MembershipRequest.ListedByProvider(role));
        }
        for (var status : Account.Status.values()) wishes.add(new MembershipRequest.AdmitFromRoster(status));
        return wishes;
    }

    private static Wish wish(String text, @Nullable Actor actor, @Nullable Owners owners) {
        var words = text.split(" ", -1);
        return switch (words[0]) {
            case "CHANGE_ROLE" ->
                new MembershipRequest.ChangeRole(given(actor), given(owners), WorkspaceRole.valueOf(words[1]));
            case "FOLLOW_PROVIDER" -> new MembershipRequest.FollowProvider(given(actor));
            case "REMOVE" -> new MembershipRequest.Remove(given(actor), given(owners));
            case "LEAVE" -> new MembershipRequest.Leave(given(owners));
            case "APPOINT" -> new MembershipRequest.AppointOwner(given(owners), words[1].equals("active"));
            case "JOIN_BY_LINK" -> new MembershipRequest.JoinByLink();
            case "CREATE" -> new MembershipRequest.Create(WorkspaceRole.valueOf(words[1]));
            case "ADMIT" -> new MembershipRequest.AdmitFromRoster(Account.Status.valueOf(words[1]));
            case "NAMED" -> new MembershipRequest.NamedByProvider(words[1].equals("listed"));
            case "LISTED" -> new MembershipRequest.ListedByProvider(WorkspaceRole.valueOf(words[1]));
            case "DROPPED" -> new MembershipRequest.DroppedByProvider();
            default -> throw new IllegalArgumentException(text);
        };
    }

    private static <T> T given(@Nullable T fact) {
        return Objects.requireNonNull(fact, "The case must name this fact");
    }

    /** The role by which the actor manages others, and whether they act on themselves. */
    private static @Nullable Actor actor(@Nullable String text) {
        if (text == null) return null;
        var words = text.split(" ", -1);
        Set<WorkspaceRole> manages = switch (words[0]) {
            case "OWNER" -> EnumSet.allOf(WorkspaceRole.class);
            case "ADMIN" -> EnumSet.of(WorkspaceRole.ADMIN, WorkspaceRole.MEMBER);
            case "NONE" -> EnumSet.noneOf(WorkspaceRole.class);
            default -> throw new IllegalArgumentException(text);
        };
        return new Actor(account(words[1]), manages);
    }

    private static @Nullable Owners owners(@Nullable String text) {
        if (text == null) return null;
        if (text.equals("none")) return new Owners(List.of());
        return new Owners(Arrays.stream(text.split(" ", -1))
                .map(MembershipRequestTest::account)
                .toList());
    }

    private static Long account(String who) {
        return switch (who) {
            case "self" -> SELF;
            case "other" -> OTHER;
            default -> throw new IllegalArgumentException(who);
        };
    }

    private static Place place(String text) {
        var words = text.split(" ", -1);
        return new Place(WorkspaceRole.valueOf(words[0]), RoleSource.valueOf(words[1]), Standing.valueOf(words[2]));
    }

    private static MembershipRequest.Answer answer(String text) {
        var words = text.split(" ", 2);
        return switch (words[0]) {
            case "STAYS" -> new MembershipRequest.Stays();
            case "REFUSED" -> new MembershipRequest.Refused(MembershipRequest.Refusal.valueOf(words[1]));
            case "CHANGE" -> {
                boolean recentSignIn = words[1].endsWith(" recent_sign_in");
                yield new Change(place(words[1].replace(" recent_sign_in", "")), recentSignIn);
            }
            default -> throw new IllegalArgumentException(text);
        };
    }
}
