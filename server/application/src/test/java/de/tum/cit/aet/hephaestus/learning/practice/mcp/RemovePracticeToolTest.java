package de.tum.cit.aet.hephaestus.learning.practice.mcp;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;

import de.tum.cit.aet.hephaestus.learning.practice.PracticeRemoval;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceContextHolder;
import de.tum.cit.aet.hephaestus.platform.web.errors.ProblemType;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.json.JsonMapper;

/** A practice with review history cannot be removed, and the refusal names the tool that stops its reviews instead. */
@Tag("unit")
class RemovePracticeToolTest {

    @AfterEach
    void clearTheWorkspace() {
        WorkspaceContextHolder.clearContext();
    }

    @Test
    void shouldNameHowToStopAPracticeThatHasReviewHistory() {
        WorkspaceContextHolder.setContext(new WorkspaceContext(10L, "workspace", "Workspace", null, null, Set.of()));
        PracticeRemoval removal = mock(PracticeRemoval.class);
        doThrow(ProblemType.PRACTICE_HAS_REVIEW_HISTORY.conflict(
                        "This practice has recorded review history and cannot be deleted.", null))
                .when(removal)
                .deletePractice(any(), eq("reviewed-before"), any());
        var tool = new RemovePracticeTool(removal, JsonMapper.builder().build());

        assertThatThrownBy(() -> tool.call(Map.of("slug", "reviewed-before", "etag", "read")))
                .isInstanceOfSatisfying(ResponseStatusException.class, refused -> {
                    assertThat(refused.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
                    assertThat(refused.getReason()).contains("review history", "Stop it", "set_practice_state");
                    assertThat(refused.getBody().getType()).isEqualTo(ProblemType.PRACTICE_HAS_REVIEW_HISTORY.uri());
                });
    }
}
