package de.tum.cit.aet.hephaestus.workspaces.spi;

import de.tum.cit.aet.hephaestus.accounts.auth.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.AiChoice;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceKind;
import de.tum.cit.aet.hephaestus.workspaces.spi.ServingAnswer.EndReason;
import de.tum.cit.aet.hephaestus.workspaces.spi.ServingAnswer.PrivateReason;
import de.tum.cit.aet.hephaestus.workspaces.spi.ServingAnswer.WaitReason;
import java.time.Instant;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import java.util.function.Predicate;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;

/**
 * May work in a workspace go on for these people? The rule reads only the facts in the request, so the caller loads
 * them, and locks them where the answer must still hold at a commit. {@code serving-cases.tsv} lists its cases.
 *
 * @param requestedAt when the work was asked for. A person who left since then does not get it, also after they joined
 *     again
 */
public record ServingRequest(Space space, Audience audience, ServingUse use, Instant requestedAt) {
    public ServingRequest {
        boolean fits = switch (audience) {
            case Nobody _ -> use.isReview();
            // The end for one writer leaves out only their words, so each writer is asked for alone.
            case People(var people) -> use != ServingUse.WROTE_IN || people.size() == 1;
            // A personal space has no board reviews.
            case Board _ -> space.kind() == WorkspaceKind.TEAM && use.isReview();
        };
        if (!fits) throw new IllegalArgumentException("This audience cannot have the use " + use);
    }

    /** @param boardReviewsOn whether the workspace lets a model read boards */
    public record Space(WorkspaceKind kind, SpaceState state, boolean practicesOn, boolean boardReviewsOn) {}

    public enum SpaceState {
        ACTIVE,
        PAUSED,
        CLOSING,
        /** Being removed, or removed. */
        GONE
    }

    /** For whom the work is. */
    public sealed interface Audience {}

    /** People by name. An empty list is a fault of the caller. Work that concerns nobody says {@link Nobody}. */
    public record People(List<Person> people) implements Audience {
        public People {
            people = List.copyOf(people);
            if (people.isEmpty()) throw new IllegalArgumentException("Name the people, or say that it is nobody");
        }
    }

    /** A review of a board. It is about nobody, and it goes on for the member who asked and sent the copy. */
    public record Board(Person askedBy) implements Audience {}

    /** Work that is about no person, such as a scan. */
    public record Nobody() implements Audience {}

    /**
     * What the rule knows of one person.
     *
     * @param hidden whether an admin hid the person in this workspace
     * @param aiChoice null when the person has made none
     */
    public record Person(
            long accountId,
            Account.Status account,
            Belonging workspace,
            boolean hidden,
            @Nullable AiChoice aiChoice) {
        /** Says nothing about the person. A log line can hold it beside the answer, which would tell their AI choice. */
        @Override
        public String toString() {
            return "Person";
        }
    }

    /**
     * Whether a person belongs to the workspace.
     *
     * @param lastLeftAt when the person last left, also if they joined again. Null when they never left. A row for a
     *     person who was never a member is no leave
     */
    public record Belonging(boolean now, @Nullable Instant lastLeftAt) {}

    /**
     * For several people an end is stronger than a wait, and a wait is stronger than a go. The models are those that
     * every one of them allows.
     */
    public ServingAnswer answer() {
        var ends = ends();
        if (!ends.isEmpty()) return new ServingAnswer.Ended(ends.iterator().next());
        var people = people();
        var noAi = accounts(people, person -> person.aiChoice() == AiChoice.NO_AI);
        if (!noAi.isEmpty()) return new ServingAnswer.PrivateEnd(PrivateReason.NO_AI, noAi);
        // No AI ended above, so only a missing choice leaves a person no model.
        var scope = use.scope(space.kind());
        var undecided =
                accounts(people, person -> scope.models(person.aiChoice()).isEmpty());
        if (!undecided.isEmpty()) return new ServingAnswer.PrivateEnd(PrivateReason.CHOOSE_FIRST, undecided);
        if (space.state() == SpaceState.PAUSED) return new ServingAnswer.Wait(WaitReason.PAUSED);
        if (space.state() == SpaceState.CLOSING) return new ServingAnswer.Wait(WaitReason.CLOSING);
        // The kind of workspace limits every use: a personal space uses no model of an undeclared kind.
        var models = EnumSet.copyOf(ServingUse.REVIEW.scope(space.kind()).modelsForNobody());
        for (var person : people) models.retainAll(scope.models(person.aiChoice()));
        return new ServingAnswer.Go(models);
    }

    private static Set<Long> accounts(List<Person> people, Predicate<Person> matches) {
        return people.stream().filter(matches).map(Person::accountId).collect(Collectors.toUnmodifiableSet());
    }

    private List<Person> people() {
        return switch (audience) {
            case Nobody _ -> List.of();
            case People(var people) -> people;
            case Board(var askedBy) -> List.of(askedBy);
        };
    }

    /** Every reason that ends the work and is not about an AI choice, the strongest first. */
    private Set<EndReason> ends() {
        var ends = EnumSet.noneOf(EndReason.class);
        if (space.state() == SpaceState.GONE) ends.add(EndReason.WORKSPACE_GONE);
        if (use.isReview() && !space.practicesOn()) ends.add(EndReason.SWITCHED_OFF);
        if (audience instanceof Board && !space.boardReviewsOn()) ends.add(EndReason.BOARD_REVIEWS_OFF);
        for (var person : people()) {
            switch (person.account()) {
                case DELETING, DELETED -> ends.add(EndReason.PERSON_GONE);
                case BLOCKED -> ends.add(EndReason.NOT_ACTIVE);
                case UNCLAIMED -> {
                    if (use == ServingUse.PERSONAL_QUESTION) ends.add(EndReason.NOT_ACTIVE);
                }
                case ACTIVE -> {}
            }
            if (use != ServingUse.WROTE_IN) addEnds(ends, person.workspace(), EndReason.NOT_A_MEMBER);
            if (use == ServingUse.REVIEW && person.hidden()) ends.add(EndReason.NOT_REVIEWED);
        }
        return ends;
    }

    private void addEnds(Set<EndReason> ends, Belonging belonging, EndReason outside) {
        if (!belonging.now()) ends.add(outside);
        // A leave at the very moment of the request counts as later, so that a tie never lets work go on.
        var left = belonging.lastLeftAt();
        if (left != null && !left.isBefore(requestedAt)) ends.add(EndReason.LEFT_SINCE);
    }
}
