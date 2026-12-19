package de.tum.cit.aet.hephaestus.workspaces.context;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;
import java.lang.reflect.AnnotatedElement;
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
import org.springframework.core.annotation.MergedAnnotation;
import org.springframework.core.annotation.MergedAnnotations;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Component;
import org.springframework.web.bind.annotation.RequestMapping;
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
     * The authorization of a member-only route, {@code WorkspaceAccessService#isMemberWithoutElevation}. A staff read
     * with {@code RequireWorkspaceAdminMembership} is not one: elevation opens the workspace's administration, so that
     * read refuses an elevated admin with 403, as it refuses a plain member.
     */
    private static final String MEMBER_ONLY = "@workspaceSecure.isMemberWithoutElevation()";

    // The mapping is built after the servlet filters, and it is read only when an instance admin would be elevated.
    private final ObjectProvider<RequestMappingHandlerMapping> handlerMapping;

    public ElevationRefusingRoutes(
            @Qualifier("requestMappingHandlerMapping") ObjectProvider<RequestMappingHandlerMapping> handlerMapping) {
        this.handlerMapping = handlerMapping;
    }

    /**
     * Whether the request's route refuses elevation. A request that no route of its path takes, for its method or media
     * type, answers like the path's routes: refused when every one of them refuses. A path with no route does not.
     */
    public boolean refuse(HttpServletRequest request) {
        RequestMappingHandlerMapping mapping = handlerMapping.getIfAvailable();
        if (mapping == null) return false;
        // The lookup writes its match into request attributes. The dispatcher makes its own lookup later, so this one
        // keeps them to itself.
        var lookup = new LocalAttributes(request);
        ServletRequestPathUtils.parseAndCache(lookup);
        HandlerMethod route = route(mapping, lookup);
        if (route != null) return refuses(route);
        List<HandlerMethod> onPath = mapping.getHandlerMethods().entrySet().stream()
                .filter(mapped -> {
                    var patterns = mapped.getKey().getPathPatternsCondition();
                    return patterns != null && patterns.getMatchingCondition(lookup) != null;
                })
                .map(Map.Entry::getValue)
                .toList();
        return !onPath.isEmpty() && onPath.stream().allMatch(ElevationRefusingRoutes::refuses);
    }

    /** The route that takes the request, or null when none takes its method or media type. */
    private static @Nullable HandlerMethod route(RequestMappingHandlerMapping mapping, HttpServletRequest request) {
        try {
            HandlerExecutionChain chain = mapping.getHandler(request);
            // Spring answers an OPTIONS request that no route maps with a handler of its own, which declares no route.
            return chain != null
                            && chain.getHandler() instanceof HandlerMethod handler
                            && AnnotatedElementUtils.hasAnnotation(handler.getMethod(), RequestMapping.class)
                    ? handler
                    : null;
        } catch (Exception noRouteForMethodOrMediaType) {
            // The dispatcher refuses this request as it would any other, so the routes of its path decide.
            return null;
        }
    }

    /** As Spring Security reads it: the method's own {@code @PreAuthorize}, else the one on its class. */
    static boolean refuses(HandlerMethod handler) {
        String expression = expression(handler.getMethod());
        if (expression == null) expression = expression(handler.getBeanType());
        return MEMBER_ONLY.equals(expression);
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
