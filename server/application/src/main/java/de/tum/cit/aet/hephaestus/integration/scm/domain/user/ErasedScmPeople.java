package de.tum.cit.aet.hephaestus.integration.scm.domain.user;

import de.tum.cit.aet.hephaestus.core.privacy.spi.PersonProcessingSuppression;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * Whether a GitHub or GitLab user is an erased person (#6185). A sync writes neither the person's mirror profile nor
 * their organization, team or repository membership. The database triggers apply the same check to every write, so
 * this one only lets a writer skip early, before a login conflict or an entity save.
 *
 * <p>A {@code false} answer admits a write. Once that transaction commits, each {@link ScmPersonWriteListener} runs:
 * an erasure that committed between this check and the write left data that the restricted-identity sweep removes.
 * One transaction wakes it once, however many people it writes.
 */
@Component
@RequiredArgsConstructor
public class ErasedScmPeople {
    private final PersonProcessingSuppression suppression;
    // Only the server role sweeps: in another role the list is empty.
    private final List<ScmPersonWriteListener> listeners;

    /** An SCM person's subject is the decimal native ID, with no team. */
    public boolean erased(long providerId, long nativeId) {
        boolean erased = suppression.isSuppressed(providerId, Long.toString(nativeId), null);
        if (!erased) admitted();
        return erased;
    }

    private void admitted() {
        if (listeners.isEmpty()) return;
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            listeners.forEach(ScmPersonWriteListener::writeAdmitted);
            return;
        }
        // One transaction's synchronizations are a set, so an equal WakeUp is registered once. A REQUIRES_NEW
        // transaction has its own set, so its commit wakes the sweep too: a thread-bound marker would outlive the
        // suspension of the outer transaction, and the inner commit would wake nothing.
        TransactionSynchronizationManager.registerSynchronization(new WakeUp(this));
    }

    /** Wakes every listener once after the transaction that admitted a write commits. */
    private record WakeUp(ErasedScmPeople owner) implements TransactionSynchronization {
        @Override
        public void afterCommit() {
            owner.listeners.forEach(ScmPersonWriteListener::writeAdmitted);
        }
    }
}
