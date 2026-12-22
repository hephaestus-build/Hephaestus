package de.tum.cit.aet.hephaestus.connections.oauth;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.api.IntegrationState;
import de.tum.cit.aet.hephaestus.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspacePurgeContributor;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceRoots;
import java.time.Instant;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Single-use store backing {@link HmacOAuthStateService}. Each issued state writes
 * a row keyed by its nonce; consumption flips {@code consumed_at} via an atomic
 * conditional UPDATE so concurrent callbacks resolve to at-most-one winner.
 *
 * <p>The HMAC guarantees authenticity + TTL; this store guarantees uniqueness.
 * Together they bound an attacker to a single callback even with a captured token
 * inside the TTL window.
 *
 * <p>Kept as a separate component (rather than inlining repository calls into
 * {@link HmacOAuthStateService}) so the store can be unit-tested with mock
 * repositories without dragging in the HMAC machinery and vice-versa.
 */
@ConditionalOnServerRole
@Component
public class OAuthStateNonceStore implements WorkspacePurgeContributor {

    private final OAuthStateNonceRepository repository;

    private final ConnectionRepository connections;
    private final WorkspaceRoots workspaces;

    public OAuthStateNonceStore(
            OAuthStateNonceRepository repository, ConnectionRepository connections, WorkspaceRoots workspaces) {
        this.repository = repository;
        this.connections = connections;
        this.workspaces = workspaces;
    }

    /**
     * Record a freshly minted nonce. Persists immediately so a subsequent consume sees
     * the row even if the issuing transaction is separate.
     */
    @Transactional
    public void issue(@Nullable String nonce, long workspaceId, IntegrationKind kind, Instant issuedAt) {
        issueRows(nonce, workspaceId, kind, issuedAt, null);
    }

    @Transactional
    public void issue(
            @Nullable String nonce,
            long workspaceId,
            IntegrationKind kind,
            Instant issuedAt,
            @Nullable Long actorAccountId) {
        issueRows(nonce, workspaceId, kind, issuedAt, actorAccountId);
    }

    @Override
    public void deleteWorkspaceData(Long workspaceId) {
        repository.deleteAllByWorkspaceId(workspaceId);
    }

    private void issueRows(
            @Nullable String nonce,
            long workspaceId,
            IntegrationKind kind,
            Instant issuedAt,
            @Nullable Long actorAccountId) {
        if (nonce == null || nonce.isEmpty()) {
            throw new IllegalArgumentException("nonce must be non-empty");
        }
        if (repository.existsById(nonce)) {
            throw new IllegalStateException("OAuth state nonce collision");
        }
        // Serialize initiation with a purge, which ends all attempts.
        workspaces.beginConnection(workspaceId);
        var sameKind = connections.findByWorkspaceId(workspaceId).stream()
                .filter(connection -> connection.getKind() == kind)
                .toList();
        Connection active = sameKind.stream()
                .filter(connection -> connection.getState() == IntegrationState.ACTIVE)
                .findFirst()
                .orElse(null);
        // A first connection gets its row when the provider has confirmed, so an attempt that nobody finishes leaves
        // none.
        repository.save(new OAuthStateNonce(
                nonce,
                workspaceId,
                kind.name(),
                issuedAt,
                actorAccountId,
                active == null ? null : active.getId(),
                active == null
                        ? sameKind.stream()
                                .mapToLong(Connection::getLifecycleGeneration)
                                .sum()
                        : active.getLifecycleGeneration()));
    }

    @Transactional(readOnly = true)
    public OAuthStateService.StateBinding boundAttempt(String nonce, OAuthStateService.StateBinding verified) {
        OAuthStateNonce stored = repository
                .findByNonceAndWorkspaceId(nonce, verified.workspaceId())
                .orElseThrow(() ->
                        new IllegalArgumentException("The connection request expired. Start the connection again."));
        return new OAuthStateService.StateBinding(
                verified.workspaceId(),
                verified.kind(),
                verified.issuedAt(),
                verified.actorAccountId(),
                stored.getConnectionId(),
                stored.getLifecycleGeneration());
    }

    /**
     * Attempt to consume {@code nonce}. Returns true exactly once per nonce; all
     * subsequent calls return false (whether the previous caller is still in
     * flight or already committed).
     *
     * <p>If the nonce row doesn't exist at all the call also returns false — this
     * covers the case where an attacker forged a state with a guessed nonce but
     * the HMAC happened to (somehow) validate; without a backing row the consume
     * still fails closed. Callers should treat false as "reject and audit".
     */
    @Transactional
    public boolean tryConsume(@Nullable String nonce, OAuthStateService.StateBinding binding) {
        if (nonce == null || nonce.isEmpty()) {
            return false;
        }
        int updated = repository.markConsumedInWorkspace(
                nonce,
                Instant.now(),
                binding.workspaceId(),
                binding.kind().name(),
                binding.issuedAt(),
                binding.actorAccountId());
        return updated == 1;
    }
}
