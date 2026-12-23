package de.tum.cit.aet.hephaestus.connections.connection;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.provider.TokenCheck;
import de.tum.cit.aet.hephaestus.connections.provider.TokenCheck.Answer;
import de.tum.cit.aet.hephaestus.connections.provider.TokenCheck.Question;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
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
     * @throws ResponseStatusException 422 if the provider refuses the token, 502 if it does not answer
     */
    Answer.Confirmed requireConfirmed(IntegrationKind kind, Question question, String unchanged) {
        TokenCheck check = checks.get(kind);
        if (check == null) {
            throw new ConnectionModeConflictException(
                    "This server has this integration turned off, so Hephaestus cannot check a new token for it.");
        }
        return switch (check.check(question)) {
            case Answer.Confirmed confirmed -> {
                String expected = question.accountId();
                // The adapter refuses a token of another account in its own words. This stops one that does not.
                if (expected != null && !expected.equals(confirmed.config().providerAccountId())) {
                    throw new IllegalStateException("The check of " + kind + " confirmed a token of another account");
                }
                yield confirmed;
            }
            case Answer.Refused(String reason) ->
                throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_CONTENT, reason);
            case Answer.Unanswered(String reason) ->
                throw new ResponseStatusException(
                        HttpStatus.BAD_GATEWAY, reason + ", so Hephaestus " + unchanged + ". Try again in a moment.");
        };
    }
}
