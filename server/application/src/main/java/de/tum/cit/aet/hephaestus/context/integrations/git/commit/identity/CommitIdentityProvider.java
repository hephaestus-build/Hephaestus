package de.tum.cit.aet.hephaestus.context.integrations.git.commit.identity;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnection;
import java.util.Map;
import java.util.Set;
import org.jspecify.annotations.Nullable;

/** A provider's own answer for the emails of one repository. An adapter never infers a person from an email. */
public interface CommitIdentityProvider {
    IntegrationKind kind();

    /**
     * Whether the correction asks about the committer and the co-authors of new commits too, and asks again after a day
     * whether an account owns an email that had none. {@code false} when the provider answers about an author only.
     */
    default boolean asksAboutEveryActor() {
        return false;
    }

    /**
     * Asks the provider. It runs with no open transaction, and it returns an answer for each question it can answer.
     *
     * @return the answers, and why the provider stopped if it left questions unasked
     */
    Batch answer(
            String nameWithOwner, long serverId, long scopeId, ActiveConnection connection, Set<Question> questions);

    record Question(String sha, String email) {}

    record Batch(Map<Question, Answer> answers, @Nullable CommitIdentityStop stop) {}

    sealed interface Answer {
        /** The provider names this account, and {@code userId} is its local user. */
        record Account(long userId, long nativeId) implements Answer {}

        /** The provider found the commit and says that no account owns the email. */
        record NoAccount() implements Answer {}

        /** The provider names an account that was erased here. Nothing may link to it. */
        record Erased() implements Answer {}
    }
}
