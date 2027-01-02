package de.tum.cit.aet.hephaestus.platform.runtime;

import de.tum.cit.aet.hephaestus.platform.web.errors.InvalidInputException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.lang.reflect.Parameter;
import java.lang.reflect.RecordComponent;
import java.util.Arrays;
import java.util.stream.Stream;
import org.springdoc.core.annotations.ParameterObject;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.HandlerInterceptor;

/**
 * Refuses a query parameter that the address does not declare. Spring ignores such a parameter, so a misspelt or
 * removed filter would give a wider list than the caller asked for.
 */
class UnknownFilterInterceptor implements HandlerInterceptor {
    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
        if (handler instanceof HandlerMethod method) {
            var declared = Arrays.stream(method.getMethod().getParameters())
                    .flatMap(UnknownFilterInterceptor::names)
                    .toList();
            if (!declared.containsAll(request.getParameterMap().keySet()))
                throw new InvalidInputException("This address has no such filter. Check the address.");
        }
        return true;
    }

    private static Stream<String> names(Parameter parameter) {
        if (parameter.isAnnotationPresent(ParameterObject.class)) {
            var components = parameter.getType().getRecordComponents();
            if (components == null) throw new IllegalStateException("Give the filters of an address as a record");
            return Arrays.stream(components).map(RecordComponent::getName);
        }
        var declared = AnnotatedElementUtils.findMergedAnnotation(parameter, RequestParam.class);
        if (declared == null) return Stream.empty();
        return Stream.of(declared.name().isEmpty() ? parameter.getName() : declared.name());
    }
}
