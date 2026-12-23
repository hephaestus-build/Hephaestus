package de.tum.cit.aet.hephaestus.architecture;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.tngtech.archunit.core.domain.JavaClass;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.privacy.PersonDataRequest;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunState;
import de.tum.cit.aet.hephaestus.aimodels.catalog.LlmCallPermitState;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.connections.inbox.ProviderEventState;
import de.tum.cit.aet.hephaestus.delivery.action.ActionState;
import de.tum.cit.aet.hephaestus.mentor.advice.AdviceState;
import de.tum.cit.aet.hephaestus.mentor.conversation.TeamMessageStatus;
import de.tum.cit.aet.hephaestus.mentor.feedback.command.CardCommandState;
import de.tum.cit.aet.hephaestus.mentor.feedback.thread.FeedbackThreadResolutionState;
import de.tum.cit.aet.hephaestus.mentor.review.TeamFeedbackState;
import de.tum.cit.aet.hephaestus.mentor.runtime.MentorAttempt;
import de.tum.cit.aet.hephaestus.mentor.runtime.MentorCheckIn;
import de.tum.cit.aet.hephaestus.mentor.runtime.MentorRequest;
import de.tum.cit.aet.hephaestus.mentor.runtime.MentorSource;
import de.tum.cit.aet.hephaestus.platform.runtime.ContinuingLifecycle;
import de.tum.cit.aet.hephaestus.platform.runtime.Lifecycle;
import de.tum.cit.aet.hephaestus.practices.model.PracticeState;
import de.tum.cit.aet.hephaestus.reviews.growth.GrowthPointState;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewBatchStatus;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewItemState;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewJobStatus;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewPracticeStatus;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStatus;
import de.tum.cit.aet.hephaestus.work.submission.TeamVersionState;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.project.HostPairing;
import java.util.ArrayDeque;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

class LifecycleContractTest extends HephaestusArchitectureTest {
    private static List<Contract<?>> contracts() {
        return List.of(
                new Contract<>(
                        TeamFeedbackState.class,
                        Set.of(TeamFeedbackState.DELIVERED, TeamFeedbackState.WITHHELD),
                        Set.of(TeamFeedbackState.DELIVERED, TeamFeedbackState.WITHHELD)),
                new Contract<>(
                        TeamMessageStatus.class,
                        Set.of(TeamMessageStatus.COMPOSED, TeamMessageStatus.NOT_COMPOSED),
                        Set.of(TeamMessageStatus.COMPOSED, TeamMessageStatus.NOT_COMPOSED)),
                new Contract<>(AgentRunState.class, Set.of(AgentRunState.QUEUED), Set.of(AgentRunState.ENDED)),
                new Contract<>(
                        LlmCallPermitState.class,
                        Set.of(LlmCallPermitState.WAITING),
                        Set.of(LlmCallPermitState.CLOSED)),
                new Contract<>(
                        ActionState.class,
                        Set.of(ActionState.PROPOSED),
                        Set.of(ActionState.DONE, ActionState.UNCERTAIN, ActionState.FAILED, ActionState.CANCELLED)),
                new Contract<>(
                        CardCommandState.class,
                        Set.of(CardCommandState.PENDING),
                        Set.of(CardCommandState.DONE, CardCommandState.REFUSED)),
                new Contract<>(
                        Account.Status.class,
                        Set.of(Account.Status.UNCLAIMED, Account.Status.ACTIVE),
                        Set.of(Account.Status.DELETED)),
                new Contract<>(
                        ProviderEventState.class, Set.of(ProviderEventState.QUEUED, ProviderEventState.DONE), Set.of()),
                new Contract<>(ConnectionState.class, Set.of(ConnectionState.ACTIVE), Set.of()),
                new Contract<>(
                        MentorAttempt.State.class,
                        Set.of(MentorAttempt.State.QUEUED),
                        Set.of(MentorAttempt.State.ENDED)),
                new Contract<>(
                        MentorSource.State.class, Set.of(MentorSource.State.LIVE), Set.of(MentorSource.State.DELETED)),
                new Contract<>(
                        MentorCheckIn.State.class,
                        Set.of(MentorCheckIn.State.ACTIVE),
                        Set.of(MentorCheckIn.State.STOPPED)),
                new Contract<>(
                        MentorRequest.State.class,
                        Set.of(MentorRequest.State.OPEN),
                        Set.of(
                                MentorRequest.State.ANSWERED,
                                MentorRequest.State.CONTINUED,
                                MentorRequest.State.FAILED,
                                MentorRequest.State.STOPPED,
                                MentorRequest.State.SUPERSEDED,
                                MentorRequest.State.EXPIRED)),
                new Contract<>(
                        ReviewItemState.class,
                        Set.of(ReviewItemState.LISTED, ReviewItemState.WITHHELD),
                        Set.of(
                                ReviewItemState.JUDGED,
                                ReviewItemState.REUSED,
                                ReviewItemState.WITHHELD,
                                ReviewItemState.TRIED)),
                new Contract<>(
                        ReviewBatchStatus.class,
                        Set.of(ReviewBatchStatus.AWAITING_CONFIRMATION, ReviewBatchStatus.RUNNING),
                        Set.of(
                                ReviewBatchStatus.COMPLETED,
                                ReviewBatchStatus.CANCELLED,
                                ReviewBatchStatus.BUDGET_EXHAUSTED)),
                new Contract<>(
                        ReviewStatus.class,
                        Set.of(ReviewStatus.QUEUED),
                        Set.of(
                                ReviewStatus.COMPLETE,
                                ReviewStatus.PARTIAL,
                                ReviewStatus.FAILED,
                                ReviewStatus.CANCELLED)),
                new Contract<>(
                        ReviewJobStatus.class,
                        Set.of(ReviewJobStatus.QUEUED),
                        Set.of(ReviewJobStatus.FAILED, ReviewJobStatus.TIMED_OUT, ReviewJobStatus.CANCELLED)),
                new Contract<>(
                        ReviewPracticeStatus.class,
                        Set.of(ReviewPracticeStatus.QUEUED),
                        Set.of(ReviewPracticeStatus.DONE, ReviewPracticeStatus.WITHHELD, ReviewPracticeStatus.FAILED)),
                new Contract<>(
                        PracticeState.class,
                        Set.of(PracticeState.DRAFT, PracticeState.ACTIVE),
                        Set.of(PracticeState.ACTIVE)),
                new Contract<>(
                        FeedbackThreadResolutionState.class, Set.of(FeedbackThreadResolutionState.PENDING), Set.of()),
                new Contract<>(AdviceState.class, Set.of(AdviceState.CURRENT), Set.of()),
                new Contract<>(
                        GrowthPointState.class, Set.of(GrowthPointState.ACTIVE), Set.of(GrowthPointState.DELETED)),
                new Contract<>(
                        TeamVersionState.class, Set.of(TeamVersionState.AVAILABLE), Set.of(TeamVersionState.ERASED)),
                new Contract<>(
                        PersonDataRequest.State.class,
                        Set.of(PersonDataRequest.State.PREVIEW),
                        Set.of(PersonDataRequest.State.COMPLETE, PersonDataRequest.State.EXPIRED)),
                new Contract<>(
                        Workspace.WorkspaceStatus.class,
                        Set.of(Workspace.WorkspaceStatus.ACTIVE),
                        Set.of(Workspace.WorkspaceStatus.PURGED)),
                new Contract<>(
                        HostPairing.Status.class,
                        Set.of(HostPairing.Status.PENDING),
                        Set.of(HostPairing.Status.APPROVED)));
    }

    @Test
    void shouldWalkEveryProductionLifecycleEnum() {
        var discovered = classes.stream()
                .filter(JavaClass::isEnum)
                .filter(type -> type.isAssignableTo(Lifecycle.class))
                .map(JavaClass::getName)
                .toList();
        assertThat(contracts().stream()
                        .map(contract -> contract.type().getName())
                        .toList())
                .as("Every Lifecycle enum must declare its initial and terminal states in this walk")
                .containsExactlyInAnyOrderElementsOf(discovered);
    }

    @ParameterizedTest
    @MethodSource("contracts")
    void shouldGiveTerminalStatesNoExit(Contract<?> contract) {
        contract.checkTerminalStates();
    }

    @ParameterizedTest
    @MethodSource("contracts")
    void shouldReachEveryStateFromAnInitialState(Contract<?> contract) {
        contract.checkReachability();
    }

    @Test
    void shouldRejectANonterminalLifecycleWithoutAnExplicitReason() {
        assertThatThrownBy(() ->
                        new Contract<>(UnmarkedLoop.class, Set.of(UnmarkedLoop.START), Set.of()).checkReachability())
                .isInstanceOf(AssertionError.class);
        assertThatThrownBy(() -> new Contract<>(UnexplainedLoop.class, Set.of(UnexplainedLoop.START), Set.of())
                        .checkReachability())
                .isInstanceOf(AssertionError.class);
        assertThatThrownBy(
                        () -> new Contract<>(DeclaredLoop.class, Set.of(DeclaredLoop.START), Set.of(DeclaredLoop.START))
                                .checkReachability())
                .isInstanceOf(AssertionError.class);
    }

    @Test
    void shouldRejectAContinuingLifecycleWithADeadEndState() {
        assertThatThrownBy(() -> new Contract<>(DeadEnd.class, Set.of(DeadEnd.START), Set.of()).checkTerminalStates())
                .isInstanceOf(AssertionError.class);
    }

    @ContinuingLifecycle("This intentionally broken test fixture claims to continue")
    private enum DeadEnd implements Lifecycle<DeadEnd> {
        START,
        END;

        @Override
        public boolean canTransitionTo(DeadEnd next) {
            return this == START && next == END;
        }
    }

    @Test
    void shouldKeepContinuingMarkersOnLifecycleEnumsOnly() {
        for (var type : classes) {
            if (type.isAnnotatedWith(ContinuingLifecycle.class)) {
                assertThat(type.isEnum()).isTrue();
                assertThat(type.isAssignableTo(Lifecycle.class)).isTrue();
            }
        }
    }

    private enum UnmarkedLoop implements Lifecycle<UnmarkedLoop> {
        START;

        @Override
        public boolean canTransitionTo(UnmarkedLoop next) {
            return true;
        }
    }

    @ContinuingLifecycle("")
    private enum UnexplainedLoop implements Lifecycle<UnexplainedLoop> {
        START;

        @Override
        public boolean canTransitionTo(UnexplainedLoop next) {
            return true;
        }
    }

    @ContinuingLifecycle("This test fixture is a continuing lifecycle")
    private enum DeclaredLoop implements Lifecycle<DeclaredLoop> {
        START;

        @Override
        public boolean canTransitionTo(DeclaredLoop next) {
            return true;
        }
    }

    private record Contract<S extends Enum<S> & Lifecycle<S>>(Class<S> type, Set<S> initial, Set<S> terminal) {
        void checkTerminalStates() {
            var states = EnumSet.allOf(type);
            for (var state : states) {
                boolean hasExit = states.stream().anyMatch(state::canTransitionTo);
                assertThat(hasExit)
                        .as("%s.%s has an exit if and only if it is nonterminal", type.getSimpleName(), state)
                        .isEqualTo(!terminal.contains(state));
            }
        }

        void checkReachability() {
            assertThat(initial).as("%s initial states", type.getSimpleName()).isNotEmpty();
            var continuing = type.getAnnotation(ContinuingLifecycle.class);
            if (continuing == null)
                assertThat(terminal)
                        .as("%s terminal states", type.getSimpleName())
                        .isNotEmpty();
            else {
                assertThat(continuing.value())
                        .as("%s continuing lifecycle reason", type.getSimpleName())
                        .isNotBlank();
                assertThat(terminal)
                        .as("%s declares a continuing lifecycle", type.getSimpleName())
                        .isEmpty();
            }
            var states = EnumSet.allOf(type);
            var reached = EnumSet.noneOf(type);
            reached.addAll(initial);
            var pending = new ArrayDeque<>(initial);
            while (!pending.isEmpty()) {
                var current = pending.removeFirst();
                for (var next : states) {
                    if (current.canTransitionTo(next) && reached.add(next)) pending.add(next);
                }
            }
            assertThat(reached)
                    .as("%s states reachable from %s", type.getSimpleName(), initial)
                    .containsExactlyInAnyOrderElementsOf(states);
        }

        @Override
        public String toString() {
            return type.getSimpleName();
        }
    }
}
