package de.tum.cit.aet.hephaestus.platform.tenancy;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executors;
import java.util.function.Supplier;
import lombok.RequiredArgsConstructor;
import org.springframework.core.task.TaskDecorator;
import org.springframework.core.task.support.ContextPropagatingTaskDecorator;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Resolve the directory entry before opening a job's first transaction. A publication stores only the ID. */
@Component
@RequiredArgsConstructor
@Transactional(propagation = Propagation.NEVER)
public class OrganizationJobs {
    /** The value of {@code hephaestus.owner_workspace} that opens the rows with no workspace. */
    public static final long NO_WORKSPACE = 0;

    private static final ScopedValue<Long> WORKSPACE = ScopedValue.newInstance();

    /** Enter after the membership check or with the workspace from a stored job. */
    public static ScopedValue.Carrier workspace(long id) {
        checkWorkspace(id);
        return ScopedValue.where(WORKSPACE, id);
    }

    /**
     * Enter for the rows that belong to the installation and to no workspace. Rows of a workspace stay closed. In a
     * transaction, use {@code ActorPlaces.inNoWorkspace}.
     */
    public static ScopedValue.Carrier noWorkspace() {
        checkSwitch(NO_WORKSPACE);
        return ScopedValue.where(WORKSPACE, NO_WORKSPACE);
    }

    private static void checkWorkspace(long id) {
        if (id <= 0) throw new IllegalArgumentException("Invalid workspace");
        checkSwitch(id);
    }

    private static void checkSwitch(long id) {
        if (WORKSPACE.isBound() && WORKSPACE.get() != id) {
            throw new IllegalStateException("Cannot switch workspaces inside a request or job");
        }
    }

    public static Optional<Long> currentWorkspace() {
        return bound().filter(id -> id != NO_WORKSPACE);
    }

    /** The value that the policies read, or nothing. */
    public static Optional<Long> bound() {
        return WORKSPACE.isBound() ? Optional.of(WORKSPACE.get()) : Optional.empty();
    }

    private final StoredOrganizations stored;

    public Optional<OrganizationContext> active(long organizationId) {
        return stored.active(organizationId);
    }

    public Optional<OrganizationContext> active(String host) {
        return stored.active(host);
    }

    public List<OrganizationContext> active() {
        return stored.active();
    }

    /**
     * Deliver a change of installation settings outside the publisher's organization and transaction.
     * Each organization reads its own data. Keep the publication open if any organization must retry.
     */
    public void onInstallationChange(Runnable change) {
        visit(active(), () -> {
            change.run();
            return Boolean.TRUE;
        });
    }

    /**
     * Runs one task of the installation in every organization, also in a suspended one and one that awaits erasure.
     * Each run has its own organization and no transaction of the caller, so the row policies apply as in a job.
     *
     * @return the results in the order of the directory
     */
    public <T> List<T> inEveryOrganization(Supplier<T> task) {
        return visit(all(), task);
    }

    /** Like {@link #inEveryOrganization}, but only where people can sign in and work now. */
    public <T> List<T> inActiveOrganizations(Supplier<T> task) {
        return visit(active(), task);
    }

    private static <T> List<T> visit(List<OrganizationContext> organizations, Supplier<T> task) {
        try (var jobs = Executors.newVirtualThreadPerTaskExecutor()) {
            return CompletableFuture.supplyAsync(() -> visitEach(organizations, task), jobs)
                    .join();
        }
    }

    private static <T> List<T> visitEach(List<OrganizationContext> organizations, Supplier<T> task) {
        var results = new ArrayList<T>();
        RuntimeException failure = null;
        for (var organization : organizations) {
            try {
                results.add(organization.bind().call(task::get));
            } catch (RuntimeException error) {
                if (failure == null) failure = error;
                else if (!failure.equals(error)) failure.addSuppressed(error);
            }
        }
        if (failure != null) throw failure;
        return results;
    }

    /** Export and erasure remain available when ordinary work stops. */
    public OrganizationContext require(long organizationId) {
        return stored.require(organizationId);
    }

    /** A privacy sweep must also visit suspended organizations and those awaiting erasure. */
    public List<OrganizationContext> all() {
        return stored.all();
    }

    /** Recovery must reserve IDs even in suspended workspaces. Read them in the transaction of the bound organization. */
    @Transactional(propagation = Propagation.MANDATORY)
    public List<Long> workspaces() {
        return stored.workspaces(requireCurrent().id());
    }

    /** Delivery cannot infer the publisher from the default host or a worker's previous task. */
    public static OrganizationContext requireCurrent() {
        return OrganizationContext.current()
                .orElseThrow(() -> new IllegalStateException("Missing organization for background work"));
    }

    /** A wake can come from any workspace. The queue worker binds the workspace of the row it takes. */
    public static TaskDecorator queueTaskDecorator() {
        var tracing = new ContextPropagatingTaskDecorator();
        return task -> {
            var organization = requireCurrent();
            Runnable traced = tracing.decorate(task);
            return () -> organization.bind().run(traced);
        };
    }

    public static TaskDecorator taskDecorator() {
        var tracing = new ContextPropagatingTaskDecorator();
        return task -> capture(tracing.decorate(task));
    }

    public static Runnable capture(Runnable task) {
        var organization = OrganizationContext.current().orElse(null);
        var workspace = bound();
        return organization == null ? task : () -> bind(organization, workspace).run(task);
    }

    public static <T> Callable<T> captureCall(Callable<T> task) {
        var organization = OrganizationContext.current().orElse(null);
        var workspace = bound();
        return organization == null ? task : () -> bind(organization, workspace).call(task::call);
    }

    public static <T> Supplier<T> captureSupplier(Supplier<T> task) {
        var organization = OrganizationContext.current().orElse(null);
        var workspace = bound();
        return organization == null ? task : () -> bind(organization, workspace).call(task::get);
    }

    private static ScopedValue.Carrier bind(OrganizationContext organization, Optional<Long> workspace) {
        var scope = organization.bind();
        if (workspace.isEmpty()) return scope;
        long id = workspace.orElseThrow();
        checkSwitch(id);
        return scope.where(WORKSPACE, id);
    }
}
