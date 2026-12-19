package de.tum.cit.aet.hephaestus.mentor.practices.feedback;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceContextHolder;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceLookup;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag("unit")
class FeedbackMarkRecoveryTest {

    @Test
    void shouldReconsiderEachFeedbackInItsWorkspaceContext() {
        var feedback = mock(FeedbackRepository.class);
        var marks = mock(FeedbackMarkListener.class);
        var workspaces = mock(WorkspaceLookup.class);
        var recovery = new FeedbackMarkRecovery(feedback, marks, workspaces);
        var first = new WorkspaceContext(3L, "first", "First", null, null, Set.of());
        var second = new WorkspaceContext(5L, "second", "Second", null, null, Set.of());
        when(workspaces.activeContexts()).thenReturn(List.of(first, second));

        var observed = new ArrayList<WorkspaceContext>();
        for (var context : List.of(first, second)) {
            UUID id = UUID.randomUUID();
            when(feedback.awaitingMarkRestoration(context.id(), FeedbackMarkListener.AWAITING_WORK))
                    .thenAnswer(call -> {
                        assertThat(WorkspaceContextHolder.getContext()).isEqualTo(context);
                        return List.of(id);
                    });
            doAnswer(call -> {
                        assertThat(WorkspaceContextHolder.getContext()).isEqualTo(context);
                        observed.add(context);
                        return null;
                    })
                    .when(marks)
                    .reconsider(context.id(), id);
        }

        recovery.reconsider();

        assertThat(observed).containsExactly(first, second);
        assertThat(WorkspaceContextHolder.getContext()).isNull();
    }
}
