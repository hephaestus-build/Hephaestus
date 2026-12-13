package de.tum.cit.aet.hephaestus.integration.scm.gitlab.common;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ch.qos.logback.classic.Level;
import de.tum.cit.aet.hephaestus.integration.scm.gitlab.common.GitLabGraphQlResponseHandler.HandleResult;
import de.tum.cit.aet.hephaestus.observability.LogCapture;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.graphql.ResponseError;
import org.springframework.graphql.client.ClientGraphQlResponse;

class GitLabGraphQlResponseHandlerTest extends BaseUnitTest {

    private static final String LOGGER = GitLabGraphQlResponseHandlerTest.class.getName() + ".caller";

    @Test
    void shouldLogTheStartOfUnclassifiedErrorsWhenTheServerSendsVeryLongOnes() {
        ResponseError error = mock(ResponseError.class);
        when(error.toString()).thenReturn("synthetic-error " + "x".repeat(100_000));
        ClientGraphQlResponse response = mock(ClientGraphQlResponse.class);
        when(response.isValid()).thenReturn(false);
        when(response.getErrors()).thenReturn(List.of(error));
        var handler = new GitLabGraphQlResponseHandler(mock(GitLabExceptionClassifier.class));

        try (var logs = new LogCapture(LOGGER)) {
            HandleResult result = handler.handle(response, "issues for group/project", LoggerFactory.getLogger(LOGGER));

            assertThat(result.action()).isEqualTo(HandleResult.Action.ABORT);
            assertThat(logs.messagesAtLeast(Level.WARN))
                    .singleElement()
                    .satisfies(message -> {
                        assertThat(message).contains("context=issues for group/project", "[synthetic-error x");
                        assertThat(message).hasSizeLessThan(1_200);
                    });
        }
    }
}
