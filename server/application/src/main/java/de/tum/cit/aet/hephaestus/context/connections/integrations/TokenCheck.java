package de.tum.cit.aet.hephaestus.context.connections.integrations;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AccountType;
import java.util.List;
import java.util.Set;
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
     * @param accountId the provider's ID of the account that the token must reach, or null if none is known yet
     * @param accountName the login or path of the account that the token must reach, or null if nobody named one. If the
     *     ID is known too, it decides, because the name can belong to another account since then
     * @param monitored the provider's IDs of the repositories that the workspace monitors and that are available now. If
     *     there are any, the token must read enough of them to show that it has access. The tool says how many that is
     * @param chosen the provider's IDs of the repositories that a person chose. The token must read each of them, and
     *     each must belong to the account
     */
    record Question(
            String serverUrl,
            String token,
            @Nullable String accountId,
            @Nullable String accountName,
            List<Long> monitored,
            Set<Long> chosen) {
        /** For a connection that exists, or for a tool whose token names its account. */
        public Question(String serverUrl, String token, @Nullable String accountId, List<Long> monitored) {
            this(serverUrl, token, accountId, null, monitored, Set.of());
        }

        @Override
        public String toString() {
            return "Question[serverUrl=" + serverUrl + ", token=***, accountId=" + accountId + ", accountName="
                    + accountName + ", monitored=" + monitored + ", chosen=" + chosen + "]";
        }
    }

    sealed interface Answer {
        /**
         * @param config what a connection with this token stores
         * @param account the account that the token reaches, or null if the check read none that a workspace can follow
         * @param chosen the chosen repositories as the provider reports them
         */
        record Confirmed(ConnectionConfig config, @Nullable Account account, List<Repository> chosen)
                implements Answer {
            public Confirmed(ConnectionConfig config) {
                this(config, null, List.of());
            }
        }

        /** @param reason a sentence for the admin that says what is wrong with the token */
        record Refused(String reason) implements Answer {}

        /**
         * The provider said nothing about the token: it failed, limits us, or did not answer in time.
         *
         * @param reason what is not known, without a full stop. The caller adds what it did not change
         * @param limit until when the provider limits requests, or null if it named no limit
         */
        record Unanswered(String reason, ProviderReply.@Nullable Throttled limit) implements Answer {
            public Unanswered(String reason) {
                this(reason, null);
            }
        }
    }

    /** An account as the provider reports it now, with its login or path. */
    record Account(String name, AccountType type) {}

    /** A repository as the provider reports it now. */
    record Repository(long nativeId, String fullPath) {
        public Repository {
            if (nativeId <= 0) throw new IllegalArgumentException("A repository requires a positive provider ID");
        }
    }
}
