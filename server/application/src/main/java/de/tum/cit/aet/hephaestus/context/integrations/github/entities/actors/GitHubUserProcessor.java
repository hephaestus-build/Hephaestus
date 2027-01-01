package de.tum.cit.aet.hephaestus.context.integrations.github.entities.actors;

import de.tum.cit.aet.hephaestus.context.entities.items.scm.common.SourceWrites;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.user.ErasedScmPeople;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.user.ProviderUser;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.user.ProviderUserRepository;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.actors.dto.GitHubUserDTO;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import java.util.Objects;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.retry.RetryTemplate;
import org.springframework.dao.CannotAcquireLockException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

/** Upserts provider evidence in a short independent transaction, before returning the caller's managed user. */
@Service
public class GitHubUserProcessor {
    private static final Logger log = LoggerFactory.getLogger(GitHubUserProcessor.class);

    private final ProviderUserRepository userRepository;
    private final ErasedScmPeople erased;
    private final TransactionTemplate requiresNewTransaction;
    private final RetryTemplate retries = new RetryTemplate(SourceWrites.CONTENTION);

    @PersistenceContext
    private @Nullable EntityManager entityManager;

    public GitHubUserProcessor(
            ProviderUserRepository userRepository, ErasedScmPeople erased, TransactionTemplate transactionTemplate) {
        this.userRepository = userRepository;
        this.erased = erased;
        this.requiresNewTransaction =
                new TransactionTemplate(Objects.requireNonNull(transactionTemplate.getTransactionManager()));
        this.requiresNewTransaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    /**
     * A caller that already owns a transaction must retry its whole use case after contention: suspending it would
     * still retain its connection and locks during backoff. Standalone calls retry only after an attempt rolls back.
     */
    public @Nullable ProviderUser findOrCreate(GitHubUserDTO dto, Long serverId) {
        return findOrCreate(dto, serverId, false);
    }

    /**
     * As {@link #findOrCreate}, for the author of an item. An erased person whom the mirror never held gets an empty
     * row here, and nowhere else. The item triggers know an erased author only by that row: without it, the item would
     * keep its text under no author (#6208).
     */
    public @Nullable ProviderUser findOrCreateAuthor(GitHubUserDTO dto, Long serverId) {
        return findOrCreate(dto, serverId, true);
    }

    private @Nullable ProviderUser findOrCreate(GitHubUserDTO dto, Long serverId, boolean itemAuthor) {
        if (dto == null || dto.getDatabaseId() == null) return null;
        var write = new UserWrite(dto, Objects.requireNonNull(dto.getDatabaseId()), serverId, itemAuthor);
        if (TransactionSynchronizationManager.isActualTransactionActive()) {
            entityManager().flush();
            requiresNewTransaction.executeWithoutResult(status -> upsert(write));
            return load(write);
        }
        return retries.invoke(() -> Objects.requireNonNull(requiresNewTransaction.execute(status -> {
                    upsert(write);
                    return Optional.ofNullable(load(write));
                })))
                .orElse(null);
    }

    private void upsert(UserWrite write) {
        // An erased person's row keeps its tombstone; skipping before the login lock also keeps their stale login from
        // renaming another person's row (#6185).
        if (erased.erased(write.serverId(), write.userId())) {
            if (write.itemAuthor()) userRepository.storeErasedTombstone(write.userId(), write.serverId());
            return;
        }
        var dto = write.dto();
        if (!userRepository.tryAcquireLoginLock(dto.login(), write.serverId()))
            throw new CannotAcquireLockException("The provider login is being changed by another transaction");
        // Separate statements see the released login before INSERT; a data-modifying CTE shares one snapshot.
        userRepository.freeLoginConflicts(dto.login(), write.userId(), write.serverId());
        userRepository.upsertUser(
                write.userId(),
                write.serverId(),
                dto.login(),
                dto.name(),
                dto.avatarUrl() != null ? dto.avatarUrl() : "",
                dto.htmlUrl() != null ? dto.htmlUrl() : "",
                dto.getEffectiveType().name(),
                dto.email(),
                dto.createdAt(),
                dto.updatedAt());
    }

    private @Nullable ProviderUser load(UserWrite write) {
        ProviderUser user = userRepository
                .findByNativeIdAndServerId(write.userId(), write.serverId())
                .orElse(null);
        if (user != null) entityManager().refresh(user);
        else log.warn("User not found after upsert: nativeId={}, serverId={}", write.userId(), write.serverId());
        return user;
    }

    /**
     * Whether the native ID names an erased person. An item refresh links them as no assignee, requested reviewer or
     * thread resolver again (#6188). The database triggers refuse such a row too, but a skipped row would stay in the
     * session's collection.
     */
    public boolean erased(long serverId, @Nullable Long nativeId) {
        return nativeId != null && erased.erased(serverId, nativeId);
    }

    /** The stored person of {@code dto}, for a removal: it must not store someone only to remove them. */
    public Optional<ProviderUser> stored(GitHubUserDTO dto, long serverId) {
        return userRepository.findByNativeIdAndServerId(Objects.requireNonNull(dto.getDatabaseId()), serverId);
    }

    public @Nullable ProviderUser ensureExists(GitHubUserDTO dto, Long serverId) {
        return findOrCreate(dto, serverId);
    }

    private EntityManager entityManager() {
        return Objects.requireNonNull(entityManager);
    }

    private record UserWrite(GitHubUserDTO dto, long userId, long serverId, boolean itemAuthor) {}
}
