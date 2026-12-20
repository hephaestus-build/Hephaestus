package de.tum.cit.aet.hephaestus.aimodels.agent.config;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.aimodels.agent.catalog.LlmConnectionInUseException;
import de.tum.cit.aet.hephaestus.aimodels.agent.catalog.LlmConnectionSlugConflictException;
import de.tum.cit.aet.hephaestus.aimodels.agent.catalog.LlmModelInUseException;
import de.tum.cit.aet.hephaestus.aimodels.agent.catalog.LlmModelSlugConflictException;
import de.tum.cit.aet.hephaestus.aimodels.agent.catalog.LlmModelUpstreamIdConflictException;
import de.tum.cit.aet.hephaestus.core.exception.ProblemType;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;

class ModelControllerAdviceTest extends BaseUnitTest {
    private final ModelControllerAdvice advice = new ModelControllerAdvice();

    /**
     * Without a {@code type} RFC 7807 collapses all five 409s to {@code about:blank}, leaving clients to
     * string-match English titles. The URIs are API surface, so a rename must be a deliberate act.
     */
    @Test
    void everyConflictCarriesItsOwnStableTypeUri() {
        List<ProblemDetail> problems = List.of(
                advice.handleConnectionInUse(new LlmConnectionInUseException(1L)),
                advice.handleModelInUse(LlmModelInUseException.ofWorkspaceAssignment(1L)),
                advice.handleConnectionSlugConflict(new LlmConnectionSlugConflictException("slug")),
                advice.handleModelSlugConflict(new LlmModelSlugConflictException(1L, "slug")),
                advice.handleModelUpstreamIdConflict(new LlmModelUpstreamIdConflictException(1L, "gpt-x")));

        assertThat(problems)
                .allSatisfy(problem -> assertThat(problem.getStatus()).isEqualTo(HttpStatus.CONFLICT.value()))
                .extracting(ProblemDetail::getType)
                .containsExactly(
                        ProblemType.LLM_CONNECTION_IN_USE.uri(),
                        ProblemType.LLM_MODEL_IN_USE.uri(),
                        ProblemType.LLM_CONNECTION_SLUG_CONFLICT.uri(),
                        ProblemType.LLM_MODEL_SLUG_CONFLICT.uri(),
                        ProblemType.LLM_MODEL_UPSTREAM_ID_CONFLICT.uri());
    }
}
