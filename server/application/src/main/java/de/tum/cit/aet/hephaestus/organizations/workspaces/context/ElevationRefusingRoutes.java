package de.tum.cit.aet.hephaestus.organizations.workspaces.context;

import de.tum.cit.aet.hephaestus.platform.web.RequestRoutes;
import jakarta.servlet.http.HttpServletRequest;
import java.lang.reflect.AnnotatedElement;
import java.util.List;
import org.jspecify.annotations.Nullable;
import org.springframework.core.annotation.MergedAnnotation;
import org.springframework.core.annotation.MergedAnnotations;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Component;
import org.springframework.web.method.HandlerMethod;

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

    private final RequestRoutes routes;

    public ElevationRefusingRoutes(RequestRoutes routes) {
        this.routes = routes;
    }

    /**
     * Whether the request's route refuses elevation. A request that no route of its path takes, for its method or media
     * type, answers like the path's routes: refused when every one of them refuses. A path with no route does not.
     */
    public boolean refuse(HttpServletRequest request) {
        HandlerMethod route = routes.find(request);
        if (route != null) return refuses(route);
        List<HandlerMethod> onPath = routes.onPath(request);
        return !onPath.isEmpty() && onPath.stream().allMatch(ElevationRefusingRoutes::refuses);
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
}
