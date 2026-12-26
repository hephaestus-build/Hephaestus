package de.tum.cit.aet.hephaestus.work.scm.domain.commit;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.ErasedAddresses;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.ErasedScmPeople;
import de.tum.cit.aet.hephaestus.work.scm.events.ScmDomainEvent;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;

/**
 * Removes an erased person from commits that their own erasure did not find. That erasure finds a commit by its link, or
 * by an address that it knew ({@link CommitEmailErasure#removeUnlinked}). A commit can hold another email of theirs, or a
 * wrong link beside it, and Git gives the email back with the next clone. So the removal runs again each time the
 * provider names the erased account beside an email. A provider can also stop naming an account for it.
 * {@link ErasedAddresses} then recognizes it, without storing it.
 */
@Component
@RequiredArgsConstructor
public class CommitErasure {
    private final CommitEmailErasure emails;
    private final CommitRepository commits;
    private final ErasedScmPeople people;
    private final ErasedAddresses erasedAddresses;
    private final CommitPersonAddresses addresses;
    private final ApplicationEventPublisher events;

    /** Whether this account of the provider belongs to an erased person. {@code false} admits a write about the account. */
    public boolean erased(long providerId, long nativeUserId) {
        return people.erased(providerId, nativeUserId);
    }

    /**
     * Removes the email when the provider's answer about it leads to an erased person: by the account that it names, or
     * by the email itself when it names none.
     *
     * @param nativeUserId the account that the provider named, or {@code null} when it answered that no account owns the
     *     email. Before the provider answered, use {@link #removeIfErasedNoreply}
     * @return whether the person is erased
     */
    public boolean removeIfErased(long providerId, @Nullable Long nativeUserId, String email) {
        if (nativeUserId == null ? !erasedAddress(providerId, email) : !erased(providerId, nativeUserId)) return false;
        removeEmail(providerId, email);
        return true;
    }

    /** Removes a numeric GitHub noreply address when its account id is an erased person's. It needs no answer. */
    public boolean removeIfErasedNoreply(long providerId, String email) {
        Long subject = CommitAuthorResolver.extractNativeIdFromNoreply(email);
        if (subject == null || !erased(providerId, subject)) return false;
        removeEmail(providerId, email);
        return true;
    }

    /**
     * Whether an address for which the provider names no account is an erased person's. Ask the provider first: an address
     * can have a new owner, whose account it then names. A new owner whose commits are stored keeps them also after their
     * own account is gone.
     */
    public boolean erasedAddress(long providerId, String email) {
        Long subject = CommitAuthorResolver.extractNativeIdFromNoreply(email);
        if (subject != null) return erased(providerId, subject);
        return erasedAddresses.isErased(providerId, email) && addresses.isNobodyElses(providerId, email);
    }

    /**
     * Removes the email of an erased person from every commit of the provider, a batch in each transaction. A commit
     * stays as it is if the email is there beside the link of another person who has it on their profile. Call it with
     * no transaction open: two batches in one transaction would take their locks out of order.
     *
     * @return the number of links that this cleared
     */
    public int removeEmail(long providerId, String email) {
        return removeEmailExcept(providerId, email, CommitEmailErasure.NO_COMMIT);
    }

    /**
     * As {@link #removeEmail}, but one commit keeps the email: the caller removes it there with the record of the answer
     * ({@link #removeEmailFrom}), so a stop in between leaves a question that is asked again.
     */
    public int removeEmailExcept(long providerId, String email, long commitId) {
        if (email.isBlank()) return 0;
        int cleared = emails.remove(providerId, email, commitId);
        keepIfNobodyElses(providerId, email);
        return cleared;
    }

    /** As {@link #removeEmail}, but only from this commit, in the caller's transaction. */
    public int removeEmailFrom(long commitId, long providerId, String email) {
        if (email.isBlank()) return 0;
        int cleared = emails.removeFromOne(providerId, email, commitId);
        keepIfNobodyElses(providerId, email);
        return cleared;
    }

    /** Call it after the removal, which also ends each wrong link beside the email. */
    private void keepIfNobodyElses(long providerId, String email) {
        if (addresses.isNobodyElses(providerId, email)) erasedAddresses.keep(providerId, email);
    }

    /** Locks stored commits for {@link #markActors}, in the caller's transaction. Lock all of them at once. */
    public void lockForMarks(List<Long> commitIds) {
        emails.lock(commitIds);
    }

    /** Marks a commit whose erased actors the provider named, and takes an erased author out of the activity with it. */
    public void markActors(long commitId, boolean author, boolean coAuthor, boolean committer) {
        commits.markErased(commitId, author, coAuthor, committer);
        if (author) events.publishEvent(new ScmDomainEvent.CommitAuthorsErased(List.of(commitId)));
    }
}
