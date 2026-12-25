package de.tum.cit.aet.hephaestus.work.scm.domain.commit;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataWriteFence;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonIdentity;
import java.util.Collection;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/**
 * Whether a commit actor that a provider names is an erased person (#6189): by its account id, or, for an actor
 * without an account, by its address ({@link CommitErasure#erasedAddress}). The check reads the provider of the
 * commit's repository. The database triggers refuse an erased link too. This check also finds the person where the
 * provider names an account that no mirror row links, and removes them from the commit.
 */
@Component
@RequiredArgsConstructor
public class ErasedCommitActors {
    private final CommitRepository commits;
    private final PersonDataWriteFence fence;
    private final CommitErasure erasure;

    /**
     * @param noAccount whether the provider said that no account owns the email. Only then can the email itself tell who
     *     it is
     */
    public boolean erased(long commitId, @Nullable Long nativeUserId, @Nullable String email, boolean noAccount) {
        Long subject = subject(nativeUserId, email);
        if (subject != null) return Boolean.TRUE.equals(commits.nativeUserErased(commitId, subject));
        if (!noAccount || email == null) return false;
        Long providerId = commits.providerIdOfCommit(commitId);
        return providerId != null && erasure.erasedAddress(providerId, email);
    }

    /** Removes the erased actors that the provider named from the commit, in the caller's transaction. */
    public void remove(long commitId, boolean author, boolean coAuthor, boolean committer) {
        erasure.markActors(commitId, author, coAuthor, committer);
    }

    /**
     * Removes the email by which the provider named an erased person from every commit of the commit's provider. It
     * uses its own transactions, so call it with none open.
     */
    public void removeEmail(long commitId, String email) {
        Long providerId = commits.providerIdOfCommit(commitId);
        if (providerId != null) erasure.removeEmail(providerId, email);
    }

    /** The account id that names an actor, or {@code null} when nothing names a provider account. */
    public @Nullable Long subject(@Nullable Long nativeUserId, @Nullable String email) {
        return nativeUserId != null
                ? nativeUserId
                : email == null ? null : CommitAuthorResolver.extractNativeIdFromNoreply(email);
    }

    /**
     * Holds the commit's actors until the caller's transaction commits, or refuses when one of them is erased. An
     * erasure waits for the hold, so a check made before a network wait cannot let commit text through after it.
     */
    public boolean holdNoneErased(long commitId, Collection<Long> subjects) {
        if (subjects.isEmpty()) {
            return true;
        }
        Long providerId = commits.providerIdOfCommit(commitId);
        return providerId != null
                && fence.holdForWrite(subjects.stream()
                        .sorted()
                        .map(subject -> new PersonIdentity(providerId, subject.toString(), null))
                        .toList());
    }
}
