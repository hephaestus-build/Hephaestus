package de.tum.cit.aet.hephaestus.work.scm.domain.commit.identity;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.api.ConnectionGrant;
import de.tum.cit.aet.hephaestus.connections.api.SourceAccess;
import java.time.Instant;
import java.util.Map;
import java.util.Set;
import org.jspecify.annotations.Nullable;

/** A provider's own answer for the emails of one repository. An adapter never infers a person from an email. */
public interface CommitIdentityProvider {
    IntegrationKind kind();

    /**
     * Asks the provider. It runs with no open transaction, and it returns an answer for each question it can answer.
     *
     * @return the answers, and why the provider stopped if it left questions unasked
     */
    Batch answer(String nameWithOwner, long providerId, long scopeId, SourceAccess credential, Set<Question> questions);

    record Question(String sha, String email) {}

    record Batch(Map<Question, Answer> answers, @Nullable Stop stop) {}

    /** The batch ended early for a reason of its credential. A question that it left unanswered spends no attempt. */
    sealed interface Stop {}

    /** The scope's credential was replaced, removed or became unreadable. Another scope may still answer. */
    record CredentialLost() implements Stop {}

    record Pause(Instant until, CredentialGeneration credential, boolean alreadyStored) implements Stop {
        public Pause(Instant until, CredentialGeneration credential) {
            this(until, credential, false);
        }
    }

    sealed interface Answer {
        /** The provider names this account, and {@code userId} is its local user. */
        record Account(long userId, long nativeId) implements Answer {}

        /** The provider found the commit and says that no account owns the email. */
        record NoAccount() implements Answer {}

        /** The provider names an account that was erased here. Nothing may link to it. */
        record Erased() implements Answer {}
    }

    record CredentialGeneration(long connectionId, long generation) {
        public static CredentialGeneration of(ConnectionGrant grant) {
            return new CredentialGeneration(grant.connectionId(), grant.credentialGeneration());
        }
    }
}
