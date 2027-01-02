package de.tum.cit.aet.hephaestus.platform.tenancy;

import lombok.RequiredArgsConstructor;
import org.aspectj.lang.ProceedingJoinPoint;
import org.aspectj.lang.annotation.Around;
import org.aspectj.lang.annotation.Aspect;
import org.aspectj.lang.annotation.Before;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.util.ReflectionUtils;

/** The scheduler lock covers the full pass. Each organization gets a separate transaction inside it. */
@Aspect
@Component
@RequiredArgsConstructor
@Order(Ordered.HIGHEST_PRECEDENCE + 20)
public class OrganizationJobAspect {
    private final ObjectProvider<OrganizationJobs> directory;

    public static final String DELIVERIES =
            "(@annotation(org.springframework.modulith.events.ApplicationModuleListener)"
                    + " || @annotation(org.springframework.transaction.event.TransactionalEventListener)"
                    + " || @annotation(org.springframework.scheduling.annotation.Async))"
                    + " && !@annotation(de.tum.cit.aet.hephaestus.platform.tenancy.InstallationJob)"
                    + " && !@annotation(de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJob)";

    @Before(DELIVERIES)
    public void requirePublisher() {
        OrganizationJobs.requireCurrent();
    }

    /**
     * A publication stores its organization and its event, so a redelivery starts without the workspace of the publisher.
     * The event names it. A listener that is already in a workspace keeps that one.
     */
    @Around("@annotation(org.springframework.modulith.events.ApplicationModuleListener) && args(event)")
    public @Nullable Object inWorkspaceOfEvent(ProceedingJoinPoint delivery, Object event) throws Throwable {
        var named = ReflectionUtils.findMethod(event.getClass(), "workspaceId");
        if (named == null || OrganizationJobs.bound().isPresent()) return delivery.proceed();
        ReflectionUtils.makeAccessible(named);
        return ReflectionUtils.invokeMethod(named, event) instanceof Long workspace
                ? OrganizationJobs.workspace(workspace).call(delivery::proceed)
                : delivery.proceed();
    }

    @Around("@annotation(job)")
    public @Nullable Object invoke(ProceedingJoinPoint invocation, OrganizationJob job) throws Throwable {
        if (job.value() == OrganizationJob.Scope.CURRENT) {
            OrganizationJobs.requireCurrent();
            return invocation.proceed();
        }
        // A manual run inside a request is local to that request.
        if (OrganizationContext.current().isPresent()) return invocation.proceed();
        var jobs = directory.getObject();
        var organizations = switch (job.value()) {
            case ACTIVE -> jobs.active();
            case INCLUDING_SUSPENDED -> jobs.all();
            case CURRENT -> throw new IllegalStateException();
        };
        Throwable failure = null;
        for (var organization : organizations) {
            try {
                organization.bind().call(invocation::proceed);
            } catch (Exception failed) {
                if (failure == null) failure = failed;
                else if (!failure.equals(failed)) failure.addSuppressed(failed);
            }
        }
        if (failure != null) throw failure;
        return null;
    }
}
