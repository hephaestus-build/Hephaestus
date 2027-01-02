package de.tum.cit.aet.hephaestus.testconfig;

import de.tum.cit.aet.hephaestus.organizations.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationContext;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import java.lang.reflect.Method;
import java.lang.reflect.Parameter;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import org.aopalliance.intercept.MethodInterceptor;
import org.aopalliance.intercept.MethodInvocation;
import org.jspecify.annotations.Nullable;
import org.springframework.aop.ProxyMethodInvocation;
import org.springframework.aop.framework.Advised;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.core.NestedExceptionUtils;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.repository.Repository;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.util.ReflectionUtils;

/**
 * A test prepares and checks the rows of its workspaces through repositories and fixtures. Such a call from a test class
 * runs in the workspace that its arguments name. A read of a repository that names none reads each workspace, and a
 * write that names none is refused.
 *
 * <p>No service of the application is changed. Its jobs, listeners, handlers and erasure steps keep the caller that they
 * have, also in a test that calls them directly, so one that forgets to open a workspace fails. A call from the
 * application to a repository stays as it is too. The calls of an {@link UnboundEntryPoint} test have no organization
 * and stay as they are.
 */
@RequiredArgsConstructor
final class TestCallers implements BeanPostProcessor, MethodInterceptor, Ordered {
    private static final String PROJECT = "de.tum.cit.aet.hephaestus.";
    private static final StackWalker STACK = StackWalker.getInstance(StackWalker.Option.RETAIN_CLASS_REFERENCE);

    private final ObjectProvider<FixtureSql> fixtures;

    /** After the processors that create the proxies. */
    @Override
    public int getOrder() {
        return LOWEST_PRECEDENCE;
    }

    @Override
    public Object postProcessAfterInitialization(Object bean, String name) {
        if (bean instanceof Advised proxy && !proxy.isFrozen() && isOfProject(proxy)) proxy.addAdvice(0, this);
        return bean;
    }

    /** A repository of the application, or a bean that only the tests have. */
    private static boolean isOfProject(Advised proxy) {
        var target = proxy.getTargetClass();
        return Stream.of(proxy.getProxiedInterfaces()).anyMatch(TestCallers::isRepository)
                || (target != null && target.getName().startsWith(PROJECT) && !ApplicationClasses.contain(target));
    }

    private static boolean isRepository(Class<?> type) {
        return Repository.class.isAssignableFrom(type) && type.getName().startsWith(PROJECT);
    }

    @Override
    public @Nullable Object invoke(MethodInvocation call) throws Throwable {
        if (OrganizationJobs.bound().isPresent()
                || OrganizationContext.current().isEmpty()
                || call.getMethod().getDeclaringClass() == Object.class
                || !isCalledByTest()) return call.proceed();
        var workspace = workspaceOf(call);
        if (workspace.isPresent()) return in(workspace.orElseThrow(), call);
        if (!(call.getThis() instanceof Repository<?, ?>)
                || !isRead(call.getMethod())
                || TransactionSynchronizationManager.isActualTransactionActive()) return call.proceed();
        var inEach = ((ProxyMethodInvocation) call).invocableClone();
        try {
            return call.proceed();
        } catch (RuntimeException refused) {
            var reason = NestedExceptionUtils.getMostSpecificCause(refused).getMessage();
            if (reason == null || !reason.contains("no workspace is bound")) throw refused;
            return inEachWorkspace((ProxyMethodInvocation) inEach);
        }
    }

    /** By the subject keywords of Spring Data. A method that changes rows needs the workspace of the rows. */
    private static boolean isRead(Method method) {
        return !AnnotatedElementUtils.hasAnnotation(method, Modifying.class)
                && Stream.of("find", "read", "get", "query", "search", "stream", "count", "exists")
                        .anyMatch(method.getName()::startsWith);
    }

    private static boolean isCalledByTest() {
        return STACK.walk(frames -> frames.<Class<?>>map(StackWalker.StackFrame::getDeclaringClass)
                .filter(type -> type.getName().startsWith(PROJECT) && type != TestCallers.class && !isGenerated(type))
                .findFirst()
                .filter(type -> !ApplicationClasses.contain(type))
                .isPresent());
    }

    /** The proxy of a package-private repository has the package of the repository. It is the callee, not the caller. */
    private static boolean isGenerated(Class<?> type) {
        return Proxy.isProxyClass(type)
                || type.getName().contains("$$")
                || type.getName().contains("$MockitoMock$");
    }

    private Optional<Long> workspaceOf(MethodInvocation call) {
        var parameters = call.getMethod().getParameters();
        var arguments = call.getArguments();
        for (int index = 0; index < parameters.length; index++) {
            var named = workspaceOf(parameters[index], arguments[index]);
            if (named.isPresent()) return named;
        }
        return Optional.empty();
    }

    private Optional<Long> workspaceOf(Parameter parameter, @Nullable Object argument) {
        return switch (argument) {
            case null -> Optional.empty();
            case Long id ->
                Optional.of(id)
                        .filter(ignored -> Set.of("workspaceId", "workspace").contains(parameter.getName()));
            case String slug ->
                parameter.getName().equals("workspaceSlug")
                        ? fixtures
                                .getObject()
                                .read(rows ->
                                        rows.queryForList("SELECT id FROM workspace WHERE slug = ?", Long.class, slug))
                                .stream()
                                .findFirst()
                        : Optional.empty();
            case Collection<?> batch -> batch.stream().findFirst().flatMap(TestCallers::ownerOf);
            default -> ownerOf(argument);
        };
    }

    private static Optional<Long> ownerOf(Object named) {
        if (!named.getClass().getName().startsWith(PROJECT)) return Optional.empty();
        if (named instanceof Workspace workspace) return Optional.ofNullable(workspace.getId());
        return Stream.of("getWorkspaceId", "workspaceId")
                .map(name -> ReflectionUtils.findMethod(named.getClass(), name))
                .filter(Objects::nonNull)
                .findFirst()
                .flatMap(owner -> {
                    ReflectionUtils.makeAccessible(owner);
                    return Optional.ofNullable((Long) ReflectionUtils.invokeMethod(owner, named));
                });
    }

    private static @Nullable Object in(long workspace, MethodInvocation call) {
        if (workspace <= 0) throw new IllegalArgumentException("The call names workspace " + workspace);
        return WorkFixtures.inWorkspace(workspace, () -> {
                    try {
                        return Optional.ofNullable(call.proceed());
                    } catch (RuntimeException | Error failure) {
                        throw failure;
                    } catch (Throwable failure) {
                        throw new IllegalStateException(failure);
                    }
                })
                .orElse(null);
    }

    private @Nullable Object inEachWorkspace(ProxyMethodInvocation call) {
        var answers = new ArrayList<Object>();
        for (long workspace : fixtures.getObject()
                .read(rows -> rows.queryForList("SELECT id FROM workspace ORDER BY id", Long.class))) {
            var answer = in(workspace, call.invocableClone());
            if (answer != null) answers.add(answer);
        }
        if (answers.isEmpty()) return null;
        return switch (answers.getFirst()) {
            case Boolean ignored -> answers.contains(true);
            case Long ignored -> answers.stream().mapToLong(Long.class::cast).sum();
            case Integer ignored ->
                answers.stream().mapToInt(Integer.class::cast).sum();
            case Optional<?> none ->
                answers.stream()
                        .filter(answer -> ((Optional<?>) answer).isPresent())
                        .findFirst()
                        .orElse(none);
            case Set<?> ignored -> new LinkedHashSet<>(rowsOf(answers));
            case Collection<?> ignored -> rowsOf(answers);
            case Object first -> first;
        };
    }

    private static List<Object> rowsOf(List<Object> answers) {
        return answers.stream()
                .<Object>flatMap(answer -> ((Collection<?>) answer).stream())
                .toList();
    }
}
