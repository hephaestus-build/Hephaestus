package de.tum.cit.aet.hephaestus.platform.tenancy;

import java.util.List;
import java.util.Optional;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executors;
import java.util.function.Supplier;
import lombok.RequiredArgsConstructor;
import org.springframework.core.task.TaskDecorator;
import org.springframework.core.task.support.ContextPropagatingTaskDecorator;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Resolve the directory entry before opening a job's first transaction. A publication stores only the ID. */
@Repository
@RequiredArgsConstructor
@Transactional(propagation = Propagation.NEVER)
public class OrganizationJobs {
    private static final ScopedValue<Long> WORKSPACE = ScopedValue.newInstance();

    /** Enter after the membership check or with the workspace from a stored job. */
    public static ScopedValue.Carrier workspace(long id) {
        checkWorkspace(id);
        return ScopedValue.where(WORKSPACE, id);
    }

    private static void checkWorkspace(long id) {
        if (id <= 0) throw new IllegalArgumentException("Invalid workspace");
        if (WORKSPACE.isBound() && WORKSPACE.get() != id) {
            throw new IllegalStateException("Cannot switch workspaces inside a request or job");
        }
    }

    public static Optional<Long> currentWorkspace() {
        return WORKSPACE.isBound() ? Optional.of(WORKSPACE.get()) : Optional.empty();
    }

    private static final String DIRECTORY = "SELECT id, host, first_organization FROM organization";
    private static final RowMapper<OrganizationContext> CONTEXT = (row, index) ->
            new OrganizationContext(row.getLong("id"), row.getString("host"), row.getBoolean("first_organization"));
    private final JdbcClient jdbc;

    public Optional<OrganizationContext> active(long organizationId) {
        return jdbc.sql(DIRECTORY + " WHERE id = ? AND state = 'ACTIVE'")
                .param(organizationId)
                .query(CONTEXT)
                .optional();
    }

    public List<OrganizationContext> active() {
        return jdbc.sql(DIRECTORY + " WHERE state = 'ACTIVE' ORDER BY id")
                .query(CONTEXT)
                .list();
    }

    /**
     * Deliver a change of installation settings outside the publisher's organization and transaction.
     * Each organization reads its own data. Keep the publication open if any organization must retry.
     */
    public void onInstallationChange(Runnable change) {
        try (var jobs = Executors.newVirtualThreadPerTaskExecutor()) {
            CompletableFuture.runAsync(() -> visitActive(change), jobs).join();
        }
    }

    private void visitActive(Runnable change) {
        RuntimeException failure = null;
        for (var organization : active()) {
            try {
                organization.bind().run(change);
            } catch (RuntimeException error) {
                if (failure == null) failure = error;
                else if (!failure.equals(error)) failure.addSuppressed(error);
            }
        }
        if (failure != null) throw failure;
    }

    /** Export and erasure remain available when ordinary work stops. */
    public OrganizationContext require(long organizationId) {
        return jdbc.sql(DIRECTORY + " WHERE id = ?")
                .param(organizationId)
                .query(CONTEXT)
                .single();
    }

    /** A privacy sweep must also visit suspended organizations and those awaiting erasure. */
    public List<OrganizationContext> all() {
        return jdbc.sql(DIRECTORY + " ORDER BY id").query(CONTEXT).list();
    }

    /** Delivery cannot infer the publisher from the default host or a worker's previous task. */
    public static OrganizationContext requireCurrent() {
        return OrganizationContext.current()
                .orElseThrow(() -> new IllegalStateException("Missing organization for background work"));
    }

    public static TaskDecorator taskDecorator() {
        var tracing = new ContextPropagatingTaskDecorator();
        return task -> capture(tracing.decorate(task));
    }

    public static Runnable capture(Runnable task) {
        var organization = OrganizationContext.current().orElse(null);
        var workspace = currentWorkspace();
        return organization == null ? task : () -> bind(organization, workspace).run(task);
    }

    public static <T> Callable<T> captureCall(Callable<T> task) {
        var organization = OrganizationContext.current().orElse(null);
        var workspace = currentWorkspace();
        return organization == null ? task : () -> bind(organization, workspace).call(task::call);
    }

    public static <T> Supplier<T> captureSupplier(Supplier<T> task) {
        var organization = OrganizationContext.current().orElse(null);
        var workspace = currentWorkspace();
        return organization == null ? task : () -> bind(organization, workspace).call(task::get);
    }

    private static ScopedValue.Carrier bind(OrganizationContext organization, Optional<Long> workspace) {
        var scope = organization.bind();
        if (workspace.isEmpty()) return scope;
        long id = workspace.orElseThrow();
        checkWorkspace(id);
        return scope.where(WORKSPACE, id);
    }
}
