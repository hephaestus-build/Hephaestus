package de.tum.cit.aet.hephaestus.aimodels.proxy;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import de.tum.cit.aet.hephaestus.agentruns.gateway.AgentGatewayErrors;
import de.tum.cit.aet.hephaestus.platform.errors.GlobalControllerAdvice;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.sql.SQLException;
import java.sql.SQLTransientConnectionException;
import java.util.List;
import org.hibernate.exception.JDBCConnectionException;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.orm.jpa.JpaSystemException;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.CannotCreateTransactionException;
import org.springframework.transaction.TransactionSystemException;
import org.springframework.web.ErrorResponseException;

/**
 * A model request that lost this server's database connection answers a sandbox {@code 503}, which the runner
 * retries, so the attempt keeps its work: never the {@code 500} that ends it as the server's own error. The rollback
 * on the lost connection is what reaches the controller, so its cause decides.
 */
class SandboxDatabaseLossAnswerTest extends BaseUnitTest {

    @Test
    void shouldAnswerAModelRequestWhoseRollbackFoundTheConnectionClosedWithServiceUnavailable() throws Exception {
        var rollback = new JpaSystemException(new RuntimeException(
                "Unable to rollback against JDBC Connection", new SQLException("Connection is closed", "08003")));

        var response = proxyFailingWith(rollback);

        assertThat(response.getStatus()).isEqualTo(503);
    }

    @Test
    void shouldAnswerEveryShapeOfALostConnectionWithServiceUnavailable() throws Exception {
        for (RuntimeException lost : List.of(
                new CannotCreateTransactionException("Could not open JPA EntityManager"),
                new JpaSystemException(new RuntimeException(new SQLTransientConnectionException("pool timed out"))),
                new JpaSystemException(new RuntimeException(
                        new SQLException("terminating connection due to crash of another server process", "57P02")))))
            assertThat(proxyFailingWith(lost).getStatus()).as(lost.toString()).isEqualTo(503);
    }

    @Test
    void shouldKeepAProtocolViolationTheServersOwnErrorHoweverItIsWrapped() throws Exception {
        var violation = new SQLException("Tried to send an out-of-range integer", "08P01");
        for (RuntimeException wrapped : List.of(
                new JpaSystemException(new RuntimeException(violation)),
                new JpaSystemException(new JDBCConnectionException("could not execute statement", violation)),
                new DataAccessResourceFailureException("could not execute statement", violation)))
            assertThat(proxyFailingWith(wrapped).getStatus())
                    .as(wrapped.toString())
                    .isEqualTo(500);
    }

    @Test
    void shouldReadALostConnectionBelowAnExceptionWithoutAState() throws Exception {
        var wrapped = new JpaSystemException(
                new RuntimeException(new SQLException("wrapper", new SQLException("Connection is closed", "08003"))));

        assertThat(proxyFailingWith(wrapped).getStatus()).isEqualTo(503);
    }

    @Test
    void shouldKeepAnAnswerThatTheRouteAlreadyDecidedWhateverItsCause() throws Exception {
        // As review preparation answers a lost commit reply (ReviewAttemptMeasurements.preparationUnavailable).
        var decided = new ErrorResponseException(
                HttpStatus.SERVICE_UNAVAILABLE, new TransactionSystemException("The commit reply was lost"));
        decided.getHeaders().set("Retry-After", "1");

        var response = proxyFailingWith(decided);

        assertThat(response.getStatus()).isEqualTo(503);
        assertThat(response.getHeader("Retry-After")).isEqualTo("1");
    }

    @Test
    void shouldAnswerAnyOtherFailureOfTheSameKindAsTheServersOwnError() throws Exception {
        var unrelated =
                new JpaSystemException(new RuntimeException("not a connection", new SQLException("x", "42P01")));

        assertThat(proxyFailingWith(unrelated).getStatus()).isEqualTo(500);
    }

    @Test
    void shouldKeepAConstraintConflictAConflict() throws Exception {
        assertThat(proxyFailingWith(new DataIntegrityViolationException("duplicate"))
                        .getStatus())
                .isEqualTo(409);
    }

    private static MockHttpServletResponse proxyFailingWith(RuntimeException failure) throws Exception {
        var proxy = mock(LlmProxyService.class);
        when(proxy.proxy(any(), any(), any(), any())).thenThrow(failure);
        return MockMvcBuilders.standaloneSetup(new LlmProxyController(proxy))
                .setControllerAdvice(new AgentGatewayErrors(), new GlobalControllerAdvice())
                .build()
                .perform(post("/internal/llm/responses")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andReturn()
                .getResponse();
    }
}
