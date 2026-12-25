package de.tum.cit.aet.hephaestus.connections.connection;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.provider.ConnectionStrategy.ConnectInitiation.Disconnected;
import de.tum.cit.aet.hephaestus.connections.provider.CredentialBundle.BearerToken;
import de.tum.cit.aet.hephaestus.connections.provider.ProviderReply;
import de.tum.cit.aet.hephaestus.connections.provider.TokenCheck;
import de.tum.cit.aet.hephaestus.connections.provider.TokenCheck.Answer;
import de.tum.cit.aet.hephaestus.connections.provider.TokenCheck.Question;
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

    /**
     * Finds the ended connection that the token reaches. It asks in the given order, and it asks no further when the
     * provider does not answer, because that one could be it.
     *
     * @param candidates at least one
     * @throws ErrorResponseException as {@link #requireConfirmed}. If the token reaches none, it says why the first one
     *     was refused
     */
    CheckedConnect.ReconnectSource requireOneConfirmed(IntegrationKind kind, List<Disconnected> candidates) {
        Answer.Refused first = null;
        for (Disconnected candidate : candidates) {
            switch (ask(kind, candidate.question())) {
                case Answer.Confirmed(var config, var account, var _) -> {
                    return new CheckedConnect.ReconnectSource(
                            new BearerToken(candidate.question().token(), null),
                            candidate.connectionId(),
                            Objects.requireNonNull(account, "A source has an account")
                                    .name(),
                            config);
                }
                case Answer.Refused refused -> first = first == null ? refused : first;
                case Answer.Unanswered unanswered -> throw unanswered(unanswered, "connected nothing");
            }
        }
        throw refused(Objects.requireNonNull(first, "No connection to ask for"));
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

    private static ErrorResponseException unanswered(Answer.Unanswered unanswered, String unchanged) {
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
