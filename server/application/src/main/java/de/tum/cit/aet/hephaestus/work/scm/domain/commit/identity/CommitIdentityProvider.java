package de.tum.cit.aet.hephaestus.work.scm.domain.commit.identity;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionFencingToken;
import de.tum.cit.aet.hephaestus.connections.connection.SourceConnection;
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
    Batch answer(
            String nameWithOwner, long providerId, long scopeId, SourceConnection connection, Set<Question> questions);

    record Question(String sha, String email) {}

    record Batch(Map<Question, Answer> answers, @Nullable Stop stop) {}

    /** The batch ended early for a reason of its credential. It never uses up the last attempt of a question. */
    sealed interface Stop {}

    /** The scope's credential was replaced, removed or became unreadable. Another scope may still answer. */
    record CredentialLost() implements Stop {}

    record Pause(Instant until, CredentialGeneration credential, Cause cause) implements Stop {
        public enum Cause {
            THROTTLE,
            /** The provider could not be reached. One repository can cause this on every read. */
            OUTAGE,
            /** Another read stored this pause before the batch reached its next question. */
            ALREADY_STORED
        }

        public Pause(Instant until, CredentialGeneration credential) {
            this(until, credential, Cause.THROTTLE);
        }

        public static Pause afterOutage(Instant until, CredentialGeneration credential) {
            return new Pause(until, credential, Cause.OUTAGE);
        }

        public static Pause alreadyStored(Instant until, CredentialGeneration credential) {
            return new Pause(until, credential, Cause.ALREADY_STORED);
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
        public static CredentialGeneration of(ConnectionFencingToken fencingToken) {
            return new CredentialGeneration(fencingToken.connectionId(), fencingToken.credentialGeneration());
        }
    }
}
