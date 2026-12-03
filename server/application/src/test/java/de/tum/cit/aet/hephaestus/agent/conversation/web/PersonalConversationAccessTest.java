package de.tum.cit.aet.hephaestus.agent.conversation.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;
import static org.junit.jupiter.api.Assertions.assertNotNull;

import de.tum.cit.aet.hephaestus.core.exception.ProblemType;
import de.tum.cit.aet.hephaestus.mentor.spi.AuthorityScope;
import de.tum.cit.aet.hephaestus.mentor.spi.MentorAuthorization.Capture;
import de.tum.cit.aet.hephaestus.mentor.spi.ScopeStamp;
import java.util.Optional;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.web.ErrorResponseException;

@Tag("unit")
class PersonalConversationAccessTest {

    @Test
    void shouldAcceptOnlyAPersonalStampForTheBoundAccount() {
        var stamp =
                new ScopeStamp(10, 1, ScopeStamp.NO_READER_POLICY, ScopeStamp.NO_GRANT, new AuthorityScope.Personal());

        assertThat(PersonalConversationAccess.requireCapture(10, new Capture.Stamped(stamp)))
                .isEqualTo(stamp);
        var wrongAccount = catchThrowableOfType(
                ErrorResponseException.class,
                () -> PersonalConversationAccess.requireCapture(20, new Capture.Stamped(stamp)));
        assertNotNull(wrongAccount);
        assertThat(wrongAccount.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        var workspace = new ScopeStamp(
                10, 1, ScopeStamp.NO_READER_POLICY, ScopeStamp.NO_GRANT, new AuthorityScope.Workspace(30, 1));
        var wrongScope = catchThrowableOfType(
                ErrorResponseException.class,
                () -> PersonalConversationAccess.requireCapture(10, new Capture.Stamped(workspace)));
        assertNotNull(wrongScope);
        assertThat(wrongScope.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
    }

    @Test
    void shouldUseTheSameProblemForMissingRowsAndRefusedAuthority() {
        var missing = catchThrowableOfType(
                ErrorResponseException.class, () -> PersonalConversationAccess.requireTurn(Optional.empty()));
        var refused = catchThrowableOfType(
                ErrorResponseException.class,
                () -> PersonalConversationAccess.requireCapture(10, new Capture.Refused()));

        assertNotNull(missing);
        assertThat(missing.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertNotNull(refused);
        assertThat(refused.getBody()).isEqualTo(missing.getBody());
    }

    @Test
    void shouldKeepBusyDistinctFromNotFound() {
        var exception = catchThrowableOfType(
                ErrorResponseException.class, () -> PersonalConversationAccess.requireCapture(10, new Capture.Busy()));

        assertNotNull(exception);
        assertThat(exception.getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
        assertThat(exception.getBody().getType()).isEqualTo(ProblemType.CONVERSATION_BUSY.uri());
        assertThat(exception.getHeaders().getFirst(HttpHeaders.RETRY_AFTER)).isEqualTo("2");
    }
}
