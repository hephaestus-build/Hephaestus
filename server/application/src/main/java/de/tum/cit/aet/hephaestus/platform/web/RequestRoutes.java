package de.tum.cit.aet.hephaestus.platform.web;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;
import java.util.Collections;
import java.util.Enumeration;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.stereotype.Component;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.HandlerExecutionChain;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;
import org.springframework.web.util.ServletRequestPathUtils;

/**
 * Tells a servlet filter which controller method will answer a request, so that the filter can read what the method
 * declares instead of keeping a copy of its path.
 */
@Component
public class RequestRoutes {

    // The mapping is built after the servlet filters.
    private final ObjectProvider<RequestMappingHandlerMapping> handlerMapping;

    public RequestRoutes(
            @Qualifier("requestMappingHandlerMapping") ObjectProvider<RequestMappingHandlerMapping> handlerMapping) {
        this.handlerMapping = handlerMapping;
    }

    /** The method that takes the request, or null when none takes its path, method or media type. */
    public @Nullable HandlerMethod find(HttpServletRequest request) {
        RequestMappingHandlerMapping mapping = handlerMapping.getIfAvailable();
        if (mapping == null) return null;
        try {
            HandlerExecutionChain chain = mapping.getHandler(lookup(request));
            // Spring answers an OPTIONS request that no route maps with a handler of its own, which declares no route.
            return chain != null
                            && chain.getHandler() instanceof HandlerMethod handler
                            && AnnotatedElementUtils.hasAnnotation(handler.getMethod(), RequestMapping.class)
                    ? handler
                    : null;
        } catch (Exception noRouteForMethodOrMediaType) {
            // The dispatcher makes the same lookup later and answers the refusal.
            return null;
        }
    }

    /** Every method on the request's path, whatever request method or media type each one takes. */
    public List<HandlerMethod> onPath(HttpServletRequest request) {
        RequestMappingHandlerMapping mapping = handlerMapping.getIfAvailable();
        if (mapping == null) return List.of();
        HttpServletRequest lookup = lookup(request);
        return mapping.getHandlerMethods().entrySet().stream()
                .filter(mapped -> {
                    var patterns = mapped.getKey().getPathPatternsCondition();
                    return patterns != null && patterns.getMatchingCondition(lookup) != null;
                })
                .map(Map.Entry::getValue)
                .toList();
    }

    /**
     * The lookup writes its match into request attributes. The dispatcher makes its own lookup later, so this one keeps
     * them to itself.
     */
    private static HttpServletRequest lookup(HttpServletRequest request) {
        var lookup = new LocalAttributes(request);
        ServletRequestPathUtils.parseAndCache(lookup);
        return lookup;
    }

    /** Reads the request's attributes and keeps every attribute that the lookup sets or removes to itself. */
    private static final class LocalAttributes extends HttpServletRequestWrapper {

        private final Map<String, @Nullable Object> local = new HashMap<>();

        LocalAttributes(HttpServletRequest request) {
            super(request);
        }

        @Override
        public @Nullable Object getAttribute(String name) {
            return local.containsKey(name) ? local.get(name) : super.getAttribute(name);
        }

        @Override
        public Enumeration<String> getAttributeNames() {
            Set<String> names = new HashSet<>(Collections.list(super.getAttributeNames()));
            local.forEach((name, value) -> {
                if (value == null) names.remove(name);
                else names.add(name);
            });
            return Collections.enumeration(names);
        }

        @Override
        public void setAttribute(String name, @Nullable Object value) {
            local.put(name, value);
        }

        @Override
        public void removeAttribute(String name) {
            local.put(name, null);
        }
    }
}
