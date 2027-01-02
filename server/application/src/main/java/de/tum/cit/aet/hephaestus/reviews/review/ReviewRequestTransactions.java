package de.tum.cit.aet.hephaestus.reviews.review;

import de.tum.cit.aet.hephaestus.ai.models.spi.ConversationContextShare;
import de.tum.cit.aet.hephaestus.context.entities.items.ItemIndexService;
import de.tum.cit.aet.hephaestus.platform.persistence.MaintenanceBarrier;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.function.Supplier;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.modulith.NamedInterface;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** The short transactions of a review request and of the event review that asks for one. Their fetches run between. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
@OwnerScope.StoredOwnerOperation
@NamedInterface(name = "review", propagate = false)
public class ReviewRequestTransactions {
    private final ConversationContextShare context;

    private final ItemIndexService items;

    private final OwnerScope owners;

    private final JdbcClient jdbc;

    @Transactional(propagation = Propagation.MANDATORY)
    public boolean maintenanceBarrierLifted() {
        return jdbc.sql("SELECT " + MaintenanceBarrier.LIFTED)
                .query(Boolean.class)
                .single();
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void lockItem(long workspaceId, long itemId) {
        items.lock(workspaceId, itemId);
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public boolean lockItemIfPresent(long workspaceId, long itemId) {
        return items.lockIfPresent(workspaceId, itemId).isPresent();
    }

    @Transactional(readOnly = true)
    public <T> T read(Supplier<T> unit) {
        return unit.get();
    }

    @Transactional
    public <T> T write(Supplier<T> unit) {
        return unit.get();
    }

    /** A write to rows that the database lets only their workspace write, such as the people of a review. */
    @Transactional
    public <T> T writeOfWorkspace(long workspaceId, Supplier<T> unit) {
        owners.ofWorkspaceJob(workspaceId);
        return unit.get();
    }

    /** A purge can already have an account owner. Keep its writes and the publication in that outer transaction. */
    @Transactional(propagation = Propagation.REQUIRES_NEW, readOnly = true)
    public <T> T readOfWorkspace(long workspaceId, Supplier<T> unit) {
        owners.ofWorkspaceJob(workspaceId);
        return unit.get();
    }

    @Transactional
    public void run(Runnable unit) {
        unit.run();
    }

    /** Shares the workspace's context fence until the running transaction ends; {@code false} while an erasure holds it. */
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean tryShareContext(long workspaceId) {
        return context.tryShare(workspaceId);
    }
}
