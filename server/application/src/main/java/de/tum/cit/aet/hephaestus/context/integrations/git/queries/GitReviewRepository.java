package de.tum.cit.aet.hephaestus.context.integrations.git.queries;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderLookup;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnections;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionProblemType;
import de.tum.cit.aet.hephaestus.context.connections.integrations.WorkspaceConnectionRef;
import de.tum.cit.aet.hephaestus.context.entities.items.integrations.scm.git.CommitMessages;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.capture.ReviewRepositoryPreparer;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.capture.ScmCapturedWork;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.stored.StoredWorkReader;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.GitOperationException;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemCaptureCode;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemCaptureException;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemSnapshot;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.RepositoryKey;
import de.tum.cit.aet.hephaestus.context.integrations.git.connections.GitCredential;
import de.tum.cit.aet.hephaestus.context.integrations.git.sync.GitCloneUrl;
import de.tum.cit.aet.hephaestus.context.integrations.git.sync.GitCredentials;
import de.tum.cit.aet.hephaestus.context.integrations.git.sync.GitRepositoryManager;
import de.tum.cit.aet.hephaestus.context.integrations.git.sync.RepositoryFetchException;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.web.cache.SnapshotMemo;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Consumer;
import lombok.RequiredArgsConstructor;
import org.eclipse.jgit.errors.MissingObjectException;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** Authorizes the exact provider repository before Git credentials cross its boundary. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
public class GitReviewRepository implements ReviewRepositoryPreparer {
    private static final String NO_RANGE = "Pinned review diff range is unavailable";

    private final GitRepositoryManager git;
    private final StoredWorkReader stored;
    private final ActiveConnections connections;
    private final GitCredentials credentials;
    private final IdentityProviderLookup providers;
    /** Only a repeatable snapshot can reuse the authorization for this work and connection. */
    private final SnapshotMemo<AccessKey, Access> accesses = new SnapshotMemo<>(Access.class);

    @Override
    public boolean isEnabled() {
        return git.isEnabled();
    }

    @Transactional(readOnly = true)
    @Override
    public Remote remote(ItemSnapshot pinned, ScmCapturedWork work) {
        return authorized(pinned, work);
    }

    private Remote authorized(ItemSnapshot pinned, ScmCapturedWork work) {
        var key = new AccessKey(
                pinned.item().workspaceId(),
                scmIntegration(pinned),
                work.sourceId(),
                work.repositoryId(),
                work.repositoryPath());
        var granted = accesses.get(key, () -> access(pinned, work));
        return new Remote(
                granted.key(),
                granted.cloneUrl(),
                granted.kind(),
                work,
                key.integration().connectionId());
    }

    /** Everything {@link #access} reads from its arguments, so two equal keys read the same rows. */
    private record AccessKey(
            long workspaceId,
            WorkspaceConnectionRef integration,
            long sourceId,
            long repositoryId,
            String repositoryPath) {}

    private record Access(RepositoryKey key, String cloneUrl, IntegrationKind kind) {}

    private Access access(ItemSnapshot pinned, ScmCapturedWork work) {
        long workspaceId = pinned.item().workspaceId();
        var integration = scmIntegration(pinned);
        var repository = stored.change(work.sourceId())
                .filter(change -> change.work().deletedAt() == null)
                .map(change -> change.work().repository())
                .orElseThrow(() ->
                        new ItemCaptureException(ItemCaptureCode.ITEM_REMOVED, "Reviewed pull request is unavailable"));
        if (repository.id() != work.repositoryId()
                || !work.repositoryPath().equals(repository.path())
                || !stored.monitors(workspaceId, integration.connectionId(), work.repositoryId(), false))
            throw new ItemCaptureException(
                    ItemCaptureCode.ITEM_NOT_VISIBLE, "Workspace does not monitor the pinned repository");
        var connection = connections
                .findActive(workspaceId, integration.connectionId())
                .orElseThrow(() ->
                        new ItemCaptureException(ItemCaptureCode.ITEM_NOT_VISIBLE, "SCM connection is unavailable"));
        if (!integration.kind().equals(connection.kind()) || integration.connectionId() != connection.connectionId())
            throw new ItemCaptureException(ItemCaptureCode.ITEM_NOT_VISIBLE, "SCM connection changed");
        var provider = providers
                .findById(repository.serverId())
                .orElseThrow(() -> new ItemCaptureException(
                        ItemCaptureCode.STORED_RECORD_INVALID, "Repository provider is missing"));
        if (!integration.kind().equals(IntegrationKind.of(provider.type())) || !connection.isAt(provider.serverUrl()))
            throw new ItemCaptureException(
                    ItemCaptureCode.ITEM_NOT_VISIBLE, "Repository belongs to another provider instance");
        String cloneUrl = GitCloneUrl.of(connection.serverUrl(), work.repositoryPath())
                .orElseThrow(() -> new ItemCaptureException(
                        ItemCaptureCode.STORED_RECORD_INVALID,
                        "Repository has an invalid provider path: repositoryId=" + work.repositoryId()));
        return new Access(new RepositoryKey(workspaceId, work.repositoryId()), cloneUrl, integration.kind());
    }

    /**
     * Mints the credential and fetches the mirror and, for a head that no branch reaches, the provider's review ref.
     * Neither call has a time bound, so a transaction that waited on them would hold its connection and row locks for as
     * long as the provider takes.
     */
    @Override
    public void fetch(Remote remote) {
        if (TransactionSynchronizationManager.isActualTransactionActive())
            throw new IllegalStateException("A reviewed repository fetches only outside a database transaction");
        var range = range(remote.work());
        var key = remote.key();
        GitCredential credential;
        try {
            credential = credentials
                    .find(key.workspaceId(), remote.connectionId(), remote.kind(), remote.cloneUrl())
                    .orElseThrow(() -> new ItemCaptureException(
                            ItemCaptureCode.SOURCE_NOT_READY, "SCM credentials are unavailable"));
        } catch (RepositoryFetchException e) {
            throw new ItemCaptureException(ItemCaptureCode.SOURCE_NOT_READY, "The SCM gave no access token now", e);
        }
        try {
            git.ensureRepository(key, remote.cloneUrl(), credential);
            if (!git.commitExists(key, range.head()))
                credentials
                        .reviewHead(remote.kind(), remote.work().number())
                        .ifPresent(ref -> git.fetchRemoteCommit(key, remote.cloneUrl(), ref, range.head(), credential));
        } catch (RepositoryFetchException e) {
            // The token can be a cached one that the provider refuses since it suspended the access: the reader waits.
            if (connections
                    .findActive(key.workspaceId(), remote.connectionId())
                    .filter(source -> source.has(ConnectionProblemType.PROVIDER_SUSPENDED))
                    .isPresent())
                throw new ItemCaptureException(
                        ItemCaptureCode.SOURCE_NOT_READY, "The provider suspends access to the repository", e);
            throw e;
        }
    }

    /**
     * Fetch the pinned range only when the mirror does not hold the range:
     * commits are content-addressed, so a held range reads as a fetch would read it.
     */
    @Override
    public PreparedReview prepareNow(Remote remote) {
        var held = inMirror(remote);
        if (held.isPresent()) return held.orElseThrow();
        fetch(remote);
        return inMirror(remote).orElseThrow(GitReviewRepository::noRange);
    }

    @Override
    public Optional<PreparedReview> inMirror(Remote remote) {
        var key = remote.key();
        var range = range(remote.work());
        if (!git.isRepositoryCloned(key)
                || !git.commitExists(key, range.head())
                || !git.commitExists(key, range.target())) return Optional.empty();
        String base;
        try {
            base = git.reviewBase(key, range.target(), range.head());
        } catch (GitOperationException failure) {
            if (failure.getCause() instanceof MissingObjectException)
                throw new ItemCaptureException(ItemCaptureCode.VERSION_UNAVAILABLE, NO_RANGE, failure);
            throw failure;
        }
        if (base == null) throw noRange();
        return Optional.of(new PreparedReview(key, range.head(), base));
    }

    private static ItemCaptureException noRange() {
        return new ItemCaptureException(ItemCaptureCode.VERSION_UNAVAILABLE, NO_RANGE);
    }

    private record Range(String head, String target) {}

    private static Range range(ScmCapturedWork work) {
        String head = Objects.requireNonNull(work.head(), "Pinned SCM work has no head");
        String base = Objects.requireNonNull(work.base(), "Pinned SCM work has no base");
        if (!head.matches("[0-9a-f]{40}|[0-9a-f]{64}") || !base.matches("[0-9a-f]{40}|[0-9a-f]{64}"))
            throw new ItemCaptureException(
                    ItemCaptureCode.VERSION_UNAVAILABLE, "Pinned SCM version has invalid Git object ids");
        return new Range(head, base);
    }

    /** SCM work always arrives through a connection; a snapshot without one is not this source's. */
    private static WorkspaceConnectionRef scmIntegration(ItemSnapshot pinned) {
        var integration = pinned.integration();
        if (integration == null)
            throw new ItemCaptureException(ItemCaptureCode.ITEM_NOT_VISIBLE, "The pinned work has no SCM connection");
        if (integration.workspaceId() != pinned.item().workspaceId()
                || !Objects.equals(pinned.item().connectionId(), integration.connectionId())
                || !integration.kind().name().equals(pinned.item().sourceTool()))
            throw new ItemCaptureException(ItemCaptureCode.ITEM_NOT_VISIBLE, "SCM connection changed");
        return integration;
    }

    @Override
    public void forEachMessage(PreparedReview range, Consumer<String> message) {
        git.forEachCommitSignature(
                range.key(),
                range.base(),
                range.head(),
                commit -> message.accept(CommitMessages.withoutTrailerAddresses(commit.message())));
    }
}
