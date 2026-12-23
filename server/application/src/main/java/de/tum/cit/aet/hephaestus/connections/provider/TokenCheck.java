package de.tum.cit.aet.hephaestus.connections.provider;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import java.util.List;
import org.jspecify.annotations.Nullable;

/**
 * Asks the provider whether a token that a person entered is good for a connection, before Hephaestus stores it. Each
 * tool that connects with a token has one, and every way to store such a token asks it.
 *
 * <p>It stores nothing and knows no workspace. No transaction may be open while the provider answers, so the caller
 * checks again what can have changed when it stores the token.
 */
public interface TokenCheck {
    IntegrationKind kind();

    Answer check(Question question);

    /**
     * @param serverUrl the provider server that the token is sent to. The caller decides whether it may be this one
     * @param accountId the provider's ID of the account that the token must reach, or null if each account is good
     * @param monitored the provider's IDs of the repositories that the workspace monitors and that are available now. If
     *     there are any, the token must read at least one of them
     */
    record Question(
            String serverUrl, String token, @Nullable String accountId, List<Long> monitored) {
        @Override
        public String toString() {
            return "Question[serverUrl=" + serverUrl + ", token=***, accountId=" + accountId + ", monitored="
                    + monitored + "]";
        }
    }

    sealed interface Answer {
        /** @param config what a connection with this token stores */
        record Confirmed(ConnectionConfig config) implements Answer {}

        /** @param reason a sentence for the admin that says what is wrong with the token */
        record Refused(String reason) implements Answer {}

        /**
         * The provider said nothing about the token: it failed, limits us, or did not answer in time.
         *
         * @param reason what is not known, without a full stop. The caller adds what it did not change
         */
        record Unanswered(String reason) implements Answer {}
    }
}
