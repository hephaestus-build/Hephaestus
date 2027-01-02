package de.tum.cit.aet.hephaestus.platform.web.errors;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;
import org.jspecify.annotations.Nullable;
import org.springframework.web.context.request.ServletWebRequest;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.method.annotation.ExceptionHandlerMethodResolver;
import org.springframework.web.servlet.mvc.method.annotation.ExceptionHandlerExceptionResolver;
import org.springframework.web.servlet.mvc.method.annotation.ServletInvocableHandlerMethod;

/**
 * Answers an exception by the type that was thrown, and by a cause only when no handler names that type. Spring alone
 * asks one advice after the other, and each advice matches the thrown type and then its causes. An advice that names
 * only a cause would thus hide a later advice that names the thrown exception, and advices of equal order come in the
 * order of their package names.
 */
public class ThrownTypeFirstExceptionResolver extends ExceptionHandlerExceptionResolver {

    private final Map<Class<?>, ExceptionHandlerMethodResolver> controllers = new ConcurrentHashMap<>();

    /** The exception handlers of one controller or one advice. */
    public record Handlers(Supplier<Object> bean, ExceptionHandlerMethodResolver methods) {}

    /** @param named the exception that the handler answers: the thrown one, or the nearest of its causes */
    public record Answer(Object bean, Method handler, Throwable named) {}

    /**
     * The handler that names the thrown exception, or else its nearest cause, or else answers every exception. Empty
     * when no handler does. A handler of {@link Exception} names no type, so it answers last.
     *
     * @param handlers in the order that decides when two name the same exception
     */
    public static Optional<Answer> answer(List<Handlers> handlers, Exception thrown) {
        // By identity: a cause can lead back to an exception that the walk has seen.
        Set<Throwable> seen = Collections.newSetFromMap(new IdentityHashMap<>());
        for (Throwable failure = thrown; failure != null && seen.add(failure); failure = failure.getCause())
            for (var asked : handlers) {
                var anything = asked.methods().resolveMethodByExceptionType(Exception.class);
                // As in Spring: handlers that answer everything that is thrown do not look at causes.
                if (anything != null && seen.size() > 1) continue;
                var method = asked.methods().resolveMethodByExceptionType(failure.getClass());
                if (method != null && !method.equals(anything))
                    return Optional.of(new Answer(asked.bean().get(), method, failure));
            }
        for (var asked : handlers) {
            var anything = asked.methods().resolveMethodByExceptionType(thrown.getClass());
            if (anything != null) return Optional.of(new Answer(asked.bean().get(), anything, thrown));
        }
        return Optional.empty();
    }

    /**
     * Spring's own method also selects by {@code @ExceptionHandler(produces)}, and it reads the class behind a JDK proxy
     * before it asks which advices apply. This one does neither: no handler here names a media type, and Spring Boot
     * proxies a controller by its class.
     */
    @Override
    protected @Nullable ServletInvocableHandlerMethod getExceptionHandlerMethod(
            @Nullable HandlerMethod route, Exception thrown, ServletWebRequest request) {
        var asked = new ArrayList<Handlers>();
        if (route != null)
            asked.add(new Handlers(
                    route::getBean,
                    controllers.computeIfAbsent(route.getBeanType(), ExceptionHandlerMethodResolver::new)));
        getExceptionHandlerAdviceCache().forEach((advice, methods) -> {
            if (advice.isApplicableToBeanType(route == null ? null : route.getBeanType()))
                asked.add(new Handlers(advice::resolveBean, methods));
        });
        return answer(asked, thrown)
                .map(answer ->
                        new ServletInvocableHandlerMethod(answer.bean(), answer.handler(), getApplicationContext()))
                .orElse(null);
    }
}
