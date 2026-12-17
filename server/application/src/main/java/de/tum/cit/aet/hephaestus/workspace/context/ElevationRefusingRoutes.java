package de.tum.cit.aet.hephaestus.workspace.context;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;
import java.lang.reflect.AnnotatedElement;
import java.util.Collections;
import java.util.Enumeration;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.core.annotation.MergedAnnotation;
import org.springframework.core.annotation.MergedAnnotations;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Component;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.HandlerExecutionChain;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;
import org.springframework.web.util.ServletRequestPathUtils;

/**
 * Tells the workspace filter, before it elevates an instance admin, whether the route reads the caller's own membership
 * and so refuses elevation. The filter then answers like for any other non-member, without asking for a passkey or
 * recording an elevation that the route would refuse.
 */
@Component
public class ElevationRefusingRoutes {

    /**
     * The authorization expressions that refuse elevation: {@code WorkspaceAccessService#isMemberWithoutElevation} and
     * {@code #isAdminWithoutElevation}, as routes declare them directly or through
     * {@code RequireWorkspaceAdminMembership}.
     */
    private static final Set<String> REFUSING =
            Set.of("@workspaceSecure.isMemberWithoutElevation()", "@workspaceSecure.isAdminWithoutElevation()");

    // The mapping is built after the servlet filters, and it is read only when an instance admin would be elevated.
    private final ObjectProvider<RequestMappingHandlerMapping> handlerMapping;

    public ElevationRefusingRoutes(
            @Qualifier("requestMappingHandlerMapping") ObjectProvider<RequestMappingHandlerMapping> handlerMapping) {
        this.handlerMapping = handlerMapping;
    }

    /** Whether the annotation-mapped handler of the request refuses elevation. A request with no such handler does not. */
    public boolean refuse(HttpServletRequest request) {
        RequestMappingHandlerMapping mapping = handlerMapping.getIfAvailable();
        if (mapping == null) return false;
        // The lookup writes its match into request attributes. The dispatcher makes its own lookup later, so this one
        // keeps them to itself.
        var lookup = new LocalAttributes(request);
        try {
            ServletRequestPathUtils.parseAndCache(lookup);
            HandlerExecutionChain chain = mapping.getHandler(lookup);
            return chain != null && chain.getHandler() instanceof HandlerMethod handler && refuses(handler);
        } catch (Exception noMatch) {
            // No method, media type or parameter matched: the dispatcher answers that request as it does today.
            return false;
        }
    }

    /** As Spring Security reads it: the method's own {@code @PreAuthorize}, else the one on its class. */
    static boolean refuses(HandlerMethod handler) {
        String expression = expression(handler.getMethod());
        if (expression == null) expression = expression(handler.getBeanType());
        return expression != null && REFUSING.contains(expression);
    }

    private static @Nullable String expression(AnnotatedElement element) {
        MergedAnnotation<PreAuthorize> annotation = MergedAnnotations.from(
                        element, MergedAnnotations.SearchStrategy.TYPE_HIERARCHY)
                .get(PreAuthorize.class);
        return annotation.isPresent() ? annotation.getString("value") : null;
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
