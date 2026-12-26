package de.tum.cit.aet.hephaestus.work.scm.domain.commit;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionEndedException;
import de.tum.cit.aet.hephaestus.connections.inbox.EventAttempt;
import de.tum.cit.aet.hephaestus.work.scm.common.SourceWrites;
import de.tum.cit.aet.hephaestus.work.scm.common.SourceWrites.SourceGrant;
import de.tum.cit.aet.hephaestus.work.scm.domain.common.DataSource;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.Repository;
import de.tum.cit.aet.hephaestus.work.scm.events.EventContext;
import de.tum.cit.aet.hephaestus.work.scm.events.RepositoryRef;
import de.tum.cit.aet.hephaestus.work.scm.events.ScmDomainEvent;
import de.tum.cit.aet.hephaestus.work.scm.events.ScmEventPayload;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Function;
import java.util.function.UnaryOperator;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.TransactionException;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Persists what JGit captured about one commit, one transaction per commit. A commit that is
 * already captured is left alone; otherwise the row is upserted with its values fitted to the column
 * widths, its file changes replaced, and — when no activity holds the commit yet — a
 * {@link ScmDomainEvent.CommitCreated} published for the listeners that fire after commit. One
 * commit's failure is contained here so a walk over thousands of commits reports it and moves on.
 */
@Service
@Slf4j
@RequiredArgsConstructor
public class CommitDetailsPersister {
    private final CommitRepository commitRepository;
    private final TransactionTemplate transactions;
    private final SourceWrites sourceWrites;
    private final ApplicationEventPublisher eventPublisher;

    /**
     * What only the provider adapter knows about the commits it hands over: the web URL scheme, how an
     * email resolves to a user, and {@code enrichment} — rows only this provider writes, run inside the
     * commit's transaction once its row exists. With a {@code grant}, a commit is stored only while the connection that
     * supplied the clone's credential is still the workspace's connection. A caller without one checks that itself, in
     * its own transaction.
     */
    public record Origin(
            Long scopeId,
            DataSource dataSource,
            IdentityProviderType provider,
            UnaryOperator<String> commitUrl,
            Function<String, @Nullable Long> userIdByEmail,
            Enrichment enrichment,
            @Nullable SourceGrant grant) {
        public Origin(
                Long scopeId,
                DataSource dataSource,
                IdentityProviderType provider,
                UnaryOperator<String> commitUrl,
                Function<String, @Nullable Long> userIdByEmail) {
            this(
                    scopeId,
                    dataSource,
                    provider,
                    commitUrl,
                    userIdByEmail,
                    (commit, details, author, committer) -> {},
                    null);
        }

        public Origin authorizedBy(SourceGrant used) {
            return new Origin(scopeId, dataSource, provider, commitUrl, userIdByEmail, enrichment, used);
        }
    }

    @FunctionalInterface
    public interface Enrichment {
        void apply(Commit commit, CommitDetails details, @Nullable Long authorId, @Nullable Long committerId);
    }

    public enum Outcome {
        CAPTURED,
        ALREADY_CAPTURED,
        FAILED
    }

    /** @throws ConnectionEndedException when the origin's connection ended, so no commit of the walk is stored any more */
    public Outcome persist(CommitDetails details, Repository repository, Origin origin, EventAttempt attempt) {
        SourceGrant grant = origin.grant();
        try {
            return Objects.requireNonNull(
                    grant == null
                            ? transactions.execute(status -> capture(details, repository, origin, attempt))
                            : sourceWrites.write(grant, () -> capture(details, repository, origin, attempt)));
        } catch (DataAccessException | TransactionException | IllegalStateException e) {
            log.warn(
                    "Commit capture failed: sha={}, repoId={}, cause={}",
                    details.sha(),
                    repository.getId(),
                    e.getClass().getSimpleName());
            return Outcome.FAILED;
        }
    }

    private Outcome capture(CommitDetails details, Repository repository, Origin origin, EventAttempt attempt) {
        Long repositoryId = repository.getId();
        if (!attempt.claim("commit.details." + repositoryId + "." + details.sha())) return Outcome.ALREADY_CAPTURED;
        Commit existing = commitRepository
                .findByShaAndRepositoryId(details.sha(), repositoryId)
                .orElse(null);
        if (existing != null && existing.getGitDetailsCapturedAt() != null) return Outcome.ALREADY_CAPTURED;

        Long authorId = origin.userIdByEmail().apply(details.authorEmail());
        Long committerId = origin.userIdByEmail().apply(details.committerEmail());
        var observation = new CommitObservation(
                repositoryId,
                details.sha(),
                fit(details.message(), Commit.MESSAGE_LENGTH),
                details.messageBody(),
                fit(origin.commitUrl().apply(details.sha()), Commit.HTML_URL_LENGTH),
                details.authoredAt(),
                details.committedAt(),
                new CommitObservation.Actor(authorId, fit(details.authorEmail(), Commit.EMAIL_LENGTH)),
                new CommitObservation.Actor(committerId, fit(details.committerEmail(), Commit.EMAIL_LENGTH)));
        observation.storeGitCapture(commitRepository, details.additions(), details.deletions(), details.changedFiles());
        commitRepository.deleteFileChanges(repositoryId, details.sha());

        Commit commit = existing != null
                ? existing
                : commitRepository
                        .findByShaAndRepositoryId(details.sha(), repositoryId)
                        .orElseThrow(() -> new IllegalStateException("Commit missing after upsert"));
        commit.getFileChanges().clear();
        // The file list of an erased author goes with their message, and Git still has both.
        var files = commitRepository.isAuthoredTextErased(repositoryId, details.sha())
                ? List.<CommitDetails.FileChange>of()
                : details.fileChanges();
        for (CommitDetails.FileChange change : files) {
            CommitFileChange fileChange = new CommitFileChange();
            fileChange.setFilename(fit(change.filename(), CommitFileChange.FILENAME_LENGTH));
            fileChange.setChangeType(change.changeType());
            fileChange.setAdditions(change.additions());
            fileChange.setDeletions(change.deletions());
            fileChange.setChanges(change.changes());
            String previous = change.previousFilename();
            fileChange.setPreviousFilename(previous == null ? null : fit(previous, CommitFileChange.FILENAME_LENGTH));
            commit.addFileChange(fileChange);
        }
        if (!files.isEmpty()) commitRepository.save(commit);

        origin.enrichment().apply(commit, details, authorId, committerId);
        // The commit list of a GitHub pull request stores a commit without the event.
        if (existing == null || !commitRepository.hasActivity(repositoryId, commit.getId()))
            publishCreated(commit, repository, origin);
        return Outcome.CAPTURED;
    }

    private void publishCreated(Commit commit, Repository repository, Origin origin) {
        EventContext context = new EventContext(
                UUID.randomUUID(),
                Instant.now(),
                origin.scopeId(),
                RepositoryRef.from(repository),
                origin.dataSource(),
                null,
                UUID.randomUUID().toString(),
                origin.provider());
        eventPublisher.publishEvent(new ScmDomainEvent.CommitCreated(ScmEventPayload.CommitData.from(commit), context));
    }

    /** Cuts a value to a column width; the provider adapters use it for the payloads they write themselves. */
    public static String fit(String value, int length) {
        return value.length() <= length ? value : value.substring(0, length);
    }
}
