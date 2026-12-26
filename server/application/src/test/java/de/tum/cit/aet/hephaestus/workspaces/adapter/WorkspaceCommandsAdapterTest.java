package de.tum.cit.aet.hephaestus.workspaces.adapter;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Named.named;
import static org.junit.jupiter.params.provider.Arguments.arguments;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.workspaces.settings.ReviewScopeRepository;
import de.tum.cit.aet.hephaestus.workspaces.settings.ReviewScopeRepositoryRepository;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.mockito.ArgumentCaptor;

class WorkspaceCommandsAdapterTest extends BaseUnitTest {
    private static final long WORKSPACE = 1L;
    private static final long GOES = 8L;
    private static final long STAYS = 9L;

    private final ReviewScopeRepositoryRepository targets = mock(ReviewScopeRepositoryRepository.class);
    private final WorkspaceCommandsAdapter commands =
            new WorkspaceCommandsAdapter(mock(WorkspaceRepository.class), targets);

    static Stream<Arguments> scopes() {
        return Stream.of(
                arguments(named("only the one that goes", null), List.of("main"), List.of("main")),
                arguments(List.of("main", "dev"), List.of("dev", "release"), List.of("main", "dev", "release")),
                arguments(named("every branch stays", List.of()), List.of("main"), List.of()),
                arguments(List.of("main"), named("every branch goes", List.of()), List.of()));
    }

    @ParameterizedTest
    @MethodSource("scopes")
    void shouldReviewWhatEitherMonitorDidWhenOneGoes(
            @Nullable List<String> own, List<String> carried, List<String> expected) {
        var going = new ReviewScopeRepository(WORKSPACE, GOES, carried);
        when(targets.findById(new ReviewScopeRepository.Key(WORKSPACE, GOES))).thenReturn(Optional.of(going));
        when(targets.findById(new ReviewScopeRepository.Key(WORKSPACE, STAYS)))
                .thenReturn(Optional.ofNullable(own).map(kept -> new ReviewScopeRepository(WORKSPACE, STAYS, kept)));

        commands.carryReviewScope(WORKSPACE, GOES, STAYS);

        verify(targets).delete(going);
        var saved = ArgumentCaptor.forClass(ReviewScopeRepository.class);
        verify(targets).save(saved.capture());
        assertThat(saved.getValue().getRepositoryMonitorId()).isEqualTo(STAYS);
        assertThat(saved.getValue().getBaseBranches()).isEqualTo(expected);
    }

    @Test
    void shouldLeaveTheScopeOfTheMonitorThatStaysWhenTheOtherHasNone() {
        var saved = new ArrayList<ReviewScopeRepository>();
        when(targets.findById(new ReviewScopeRepository.Key(WORKSPACE, GOES))).thenReturn(Optional.empty());
        lenient().when(targets.save(any())).thenAnswer(call -> {
            saved.add(call.getArgument(0));
            return call.getArgument(0);
        });

        commands.carryReviewScope(WORKSPACE, GOES, STAYS);

        assertThat(saved).isEmpty();
    }
}
