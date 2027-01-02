package de.tum.cit.aet.hephaestus.context.connections.connection;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ConnectionStrategy.ConnectInitiation.Disconnected;
import de.tum.cit.aet.hephaestus.context.connections.integrations.CredentialBundle.BearerToken;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ProviderReply;
import de.tum.cit.aet.hephaestus.context.connections.integrations.TokenCheck;
import de.tum.cit.aet.hephaestus.context.connections.integrations.TokenCheck.Answer;
import de.tum.cit.aet.hephaestus.context.connections.integrations.TokenCheck.Question;
import de.tum.cit.aet.hephaestus.platform.web.errors.InvalidInputException;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.ErrorResponseException;
import org.springframework.web.server.ResponseStatusException;

/** Asks the one check of a tool, and says the same to a person whichever way the token came in. */
@Component
class TokenChecks {
    private final Map<IntegrationKind, TokenCheck> checks;

    TokenChecks(List<TokenCheck> checks) {
        this.checks = checks.stream().collect(Collectors.toUnmodifiableMap(TokenCheck::kind, Function.identity()));
    }

    /**
     * @param unchanged what the caller leaves as it is if the provider does not answer, as the end of a sentence
     * @throws ConnectionModeConflictException if the tool is off on this server, so no token is sent to it
     * @throws ErrorResponseException 422 if the provider refuses the token, 503 with the wait if it limits requests, 502
     *     if it does not answer
     */
    Answer.Confirmed requireConfirmed(IntegrationKind kind, Question question, String unchanged) {
        return switch (ask(kind, question)) {
            case Answer.Confirmed confirmed -> confirmed;
            case Answer.Refused refused -> throw refused(refused);
            case Answer.Unanswered unanswered -> throw unanswered(unanswered, unchanged);
        };
    }

    CheckedConnect.ReconnectSource requireConfirmed(IntegrationKind kind, List<Disconnected> candidates, long id) {
        var question = candidates.stream()
                .filter(candidate -> candidate.connectionId() == id)
                .findFirst()
                .orElseThrow(() -> new InvalidInputException("Choose a disconnected connection in this workspace."))
                .question();
        var confirmed = requireConfirmed(kind, question, "connected nothing");
        return new CheckedConnect.ReconnectSource(
                new BearerToken(question.token(), null),
                id,
                Objects.requireNonNull(confirmed.account()),
                confirmed.config());
    }

    private Answer ask(IntegrationKind kind, Question question) {
        TokenCheck check = checks.get(kind);
        if (check == null) {
            throw new ConnectionModeConflictException(
                    "This server has this integration turned off, so Hephaestus cannot check a new token for it.");
        }
        Answer answer = check.check(question);
        // The adapter refuses a token of another account in its own words. This stops one that does not.
        if (question.accountId() != null
                && answer instanceof Answer.Confirmed confirmed
                && !question.accountId().equals(confirmed.config().tokenAccountId())) {
            throw new IllegalStateException("The check of " + kind + " confirmed a token of another account");
        }
        return answer;
    }

    private static ErrorResponseException refused(Answer.Refused refused) {
        return new ResponseStatusException(HttpStatus.UNPROCESSABLE_CONTENT, refused.reason());
    }

    /** @param unchanged what Hephaestus did or cannot do now, as the end of a sentence */
    static ErrorResponseException unanswered(Answer.Unanswered unanswered, String unchanged) {
        String kept = unanswered.reason() + ", so Hephaestus " + unchanged + ". Try again ";
        ProviderReply.Throttled limit = unanswered.limit();
        if (limit == null) return new ResponseStatusException(HttpStatus.BAD_GATEWAY, kept + "in a moment.");
        Instant now = Instant.now();
        // Not a ResponseStatusException: its headers are read-only.
        var limited = new ErrorResponseException(HttpStatus.SERVICE_UNAVAILABLE);
        limited.setDetail(kept + limit.waitInWords(now) + ".");
        limited.getHeaders().set(HttpHeaders.RETRY_AFTER, Long.toString(limit.waitSeconds(now)));
        return limited;
    }
}
