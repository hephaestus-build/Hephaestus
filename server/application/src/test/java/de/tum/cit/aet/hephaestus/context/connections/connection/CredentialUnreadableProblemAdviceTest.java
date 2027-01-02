package de.tum.cit.aet.hephaestus.context.connections.connection;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

class CredentialUnreadableProblemAdviceTest extends BaseUnitTest {
    @Test
    void shouldAskThePersonToReloadWhenTheConnectionEndedDuringTheRequest() {
        var problem = new CredentialUnreadableProblemAdvice().handle(new ConnectionEndedException(17L));

        assertThat(problem.getStatus()).isEqualTo(HttpStatus.CONFLICT.value());
        assertThat(problem.getDetail()).isEqualTo("The connection changed. Reload the page and try again.");
    }
}
