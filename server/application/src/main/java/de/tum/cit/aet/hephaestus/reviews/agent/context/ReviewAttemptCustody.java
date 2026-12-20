package de.tum.cit.aet.hephaestus.reviews.agent.context;

import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunRef;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunState;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRuns;
import de.tum.cit.aet.hephaestus.reviews.agent.handler.ResultAdmissionService.AdmissionIdentity;
import de.tum.cit.aet.hephaestus.reviews.agent.handler.spi.PreparedJobInputs;
import de.tum.cit.aet.hephaestus.reviews.agent.job.ReviewRunKind;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Supplier;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.modulith.NamedInterface;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * The custody of a review attempt's inputs while a sandbox runs it: the folder that the capture froze and the READY
 * receipt that vouches for the people it copied. A sandbox run is many gateway requests, so the inputs are held from
 * the first request that needs them until the run ends, not for one request. Both review run kinds hold their inputs
 * here: a measuring run the capture, a composing run the inputs it restores.
 *
 * <p>Each replica holds its local inputs. A new replica restores the attempt's published snapshot from PostgreSQL.
 */
@Component
@NamedInterface(name = "evidence", propagate = false)
public class ReviewAttemptCustody {

    private static final Logger log = LoggerFactory.getLogger(ReviewAttemptCustody.class);

    private final AgentRuns runs;
    private final Map<AdmissionIdentity, Held> held = new ConcurrentHashMap<>();

    public ReviewAttemptCustody(AgentRuns runs) {
        this.runs = runs;
    }

    /** The verified inputs of a review, under the digest of the basis row that they were read from. */
    @NamedInterface(name = "evidence", propagate = false)
    public record Retained(String digest, Map<String, byte[]> files) {}

    /**
     * The attempt's inputs: prepared by the first call, and held until {@link #release}. A later call of the same
     * attempt waits for the first one and answers the same inputs; calls of other attempts never wait for it. A
     * {@code prepare} that throws holds nothing, so a later call prepares again, with its own {@code prepare}: a
     * composition whose inputs were erased then holds the inputs it stages without them. Call it outside a
     * transaction: preparing reads the providers.
     */
    public PreparedJobInputs hold(AdmissionIdentity attempt, Supplier<PreparedJobInputs> prepare) {
        return held.computeIfAbsent(attempt, key -> new Held()).get(prepare);
    }

    /**
     * The retained composition inputs of an attempt that this replica holds, read once while their digest stays the
     * same. A composition renders from them on every route, and each read decodes and verifies every retained file. The
     * caller checks their custody before each use; inputs under another digest are read again, and kept under the digest
     * that the read verified. They go with the attempt's inputs, by the same releases. An attempt that this replica does
     * not hold reads them every time: that read checks their custody itself.
     *
     * @return null when the attempt's inputs were released before or while they were read: they must not be used
     */
    public @Nullable Map<String, byte[]> retained(AdmissionIdentity attempt, String digest, Supplier<Retained> read) {
        Held inputs = held.get(attempt);
        return inputs == null ? read.get().files() : inputs.retained(digest, read);
    }

    /** Keeps the inputs that the attempt's restore verified, so its first composition route reads none again. */
    public void retain(AdmissionIdentity attempt, Retained inputs) {
        Held kept = held.get(attempt);
        if (kept != null) kept.retain(inputs);
    }

    /**
     * Releases the attempt's inputs once the caller's transaction commits, or now outside one: its folder is retired,
     * and its capture closes. A transaction that rolls back keeps them, since its run did not end.
     */
    public void release(AdmissionIdentity attempt) {
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            close(attempt);
            return;
        }
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                close(attempt);
            }
        });
    }

    /**
     * Releases the inputs of every attempt whose run no longer holds them, such as one cancelled with its review: its
     * run ended, or a later claim holds it.
     */
    public void releaseEnded() {
        for (AdmissionIdentity attempt : held.keySet()) {
            boolean live = runs.facts(new AgentRunRef(attempt.runId(), attempt.workspaceId()))
                    .filter(run -> run.state() == AgentRunState.LEASED)
                    .filter(run -> run.leaseEpoch() == ReviewRunKind.epoch(attempt.attempt()))
                    .isPresent();
            if (!live) close(attempt);
        }
    }

    /** Releases now the inputs of every attempt of a job that this replica holds, as an erasure of its people does. */
    public void releaseJob(UUID jobId) {
        for (AdmissionIdentity attempt : held.keySet()) if (attempt.jobId().equals(jobId)) close(attempt);
    }

    private void close(AdmissionIdentity attempt) {
        Held inputs = held.remove(attempt);
        if (inputs == null) return;
        try {
            inputs.close();
        } catch (RuntimeException failure) {
            // The sweep of ended attempt folders removes what this close left.
            log.atWarn()
                    .addKeyValue("event.name", "agent.review.custody_release_failed")
                    .addKeyValue("error.type", failure.getClass().getName())
                    .setCause(failure)
                    .log("Could not release a review attempt's inputs");
        }
    }

    /** One attempt's inputs, prepared once. */
    private static final class Held {
        private @Nullable PreparedJobInputs inputs;
        private @Nullable Retained retained;
        private boolean closed;

        private final ReentrantLock preparation = new ReentrantLock();

        /** Guards {@link #inputs}, {@link #retained} and {@link #closed}. */
        private final ReentrantLock state = new ReentrantLock();

        PreparedJobInputs get(Supplier<PreparedJobInputs> prepare) {
            preparation.lock();
            try {
                state.lock();
                try {
                    if (closed) throw new IllegalStateException("The attempt's inputs were released");
                    if (inputs != null) return inputs;
                } finally {
                    state.unlock();
                }
                // Capture admission can wait for erasure. Release must never wait for that admission.
                PreparedJobInputs prepared = prepare.get();
                state.lock();
                try {
                    if (closed) {
                        prepared.close();
                        throw new IllegalStateException("The attempt's inputs were released");
                    }
                    inputs = prepared;
                    return prepared;
                } finally {
                    state.unlock();
                }
            } finally {
                preparation.unlock();
            }
        }

        /** The inputs kept under {@code digest}, or read now; null once released, also while they were read. */
        @Nullable
        Map<String, byte[]> retained(String digest, Supplier<Retained> read) {
            state.lock();
            try {
                if (closed) return null;
                var kept = retained;
                if (kept != null && kept.digest().equals(digest)) return kept.files();
            } finally {
                state.unlock();
            }
            var fresh = read.get();
            state.lock();
            try {
                if (closed) return null;
                retained = fresh;
                return fresh.files();
            } finally {
                state.unlock();
            }
        }

        void retain(Retained inputs) {
            state.lock();
            try {
                if (!closed) retained = inputs;
            } finally {
                state.unlock();
            }
        }

        void close() {
            state.lock();
            try {
                closed = true;
                retained = null;
                if (inputs != null) inputs.close();
            } finally {
                state.unlock();
            }
        }
    }
}
