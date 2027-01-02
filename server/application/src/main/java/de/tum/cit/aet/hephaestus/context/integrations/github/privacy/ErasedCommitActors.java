package de.tum.cit.aet.hephaestus.context.integrations.github.privacy;

import de.tum.cit.aet.hephaestus.context.integrations.git.entities.CommitRepository;
import de.tum.cit.aet.hephaestus.context.integrations.git.privacy.CommitErasure;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.commit.GitHubCommitAddressRules;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.Removals;
import java.util.Collection;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/**
 * Whether a commit actor that a provider names is an erased person (#6189): by its account id, or, for an actor
 * without an account, by its address ({@link CommitErasure#erasedAddress}). The check reads the provider of the
 * commit's repository. It can also find the person when the provider names
 * an account that has no local row.
 */
@Component
@RequiredArgsConstructor
public class ErasedCommitActors {
    private final CommitRepository commits;
    private final Removals removals;
    private final CommitErasure erasure;

    /**
     * @param noAccount whether the provider said that no account owns the email. Only then can the email itself tell who
     *     it is
     */
    public boolean erased(long commitId, @Nullable Long nativeUserId, @Nullable String email, boolean noAccount) {
        Long subject = subject(nativeUserId, email);
        if (subject != null) return Boolean.TRUE.equals(commits.nativeUserErased(commitId, subject));
        if (!noAccount || email == null) return false;
        Long serverId = commits.serverIdOfCommit(commitId);
        return serverId != null && erasure.erasedAddress(serverId, email);
    }

    /**
     * Those of the accounts that are erased. Each account is held until the caller's transaction ends, so an erasure that
     * starts later waits for it and then finds what the transaction stored. Call it before the first commit is locked.
     */
    public Set<Long> holdAndFindErased(long serverId, Collection<Long> accounts) {
        removals.holdBeforeAdmission(accounts.stream()
                .sorted()
                .map(account -> new PersonIdentity(serverId, account.toString(), null))
                .toList());
        return accounts.stream()
                .filter(account -> erasure.erased(serverId, account))
                .collect(Collectors.toSet());
    }

    /** Whether an email for which the provider names no account is an erased person's: {@link CommitErasure#erasedAddress}. */
    public boolean erasedAddress(long serverId, String email) {
        return erasure.erasedAddress(serverId, email);
    }

    /** Locks the commits that {@link #remove} is about to change, all at once: {@link CommitErasure#lockForMarks}. */
    public void lockForRemoval(List<Long> commitIds) {
        erasure.lockForMarks(commitIds);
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
        Long serverId = commits.serverIdOfCommit(commitId);
        if (serverId != null) erasure.removeEmail(serverId, email);
    }

    /** As {@link #removeEmail(long, String)}, for a caller that knows the provider. */
    public void removeEmailAtProvider(long serverId, String email) {
        erasure.removeEmail(serverId, email);
    }

    /** The account id that names an actor, or {@code null} when nothing names a provider account. */
    public @Nullable Long subject(@Nullable Long nativeUserId, @Nullable String email) {
        return nativeUserId != null
                ? nativeUserId
                : email == null ? null : GitHubCommitAddressRules.extractNativeIdFromNoreply(email);
    }

    /**
     * Holds the commit's actors until the caller's transaction commits, or refuses when one of them is erased. An
     * erasure waits for the hold, so a check made before a network wait cannot let commit text through after it.
     */
    public boolean holdNoneErased(long commitId, Collection<Long> subjects) {
        if (subjects.isEmpty()) {
            return true;
        }
        Long serverId = commits.serverIdOfCommit(commitId);
        return serverId != null
                && removals.holdForWrite(subjects.stream()
                        .sorted()
                        .map(subject -> new PersonIdentity(serverId, subject.toString(), null))
                        .toList());
    }
}
