package de.tum.cit.aet.hephaestus.organizations.workspaces.context;

import static java.lang.annotation.ElementType.TYPE;
import static java.lang.annotation.RetentionPolicy.RUNTIME;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.lang.annotation.Documented;
import java.lang.annotation.Retention;
import java.lang.annotation.Target;
import org.springframework.core.annotation.AliasFor;
import org.springframework.web.bind.annotation.RestController;

/**
 * Marks a workspace-scoped controller on the server runtime.
 *
 * <p>Controllers annotated with {@code @WorkspaceScopedController} automatically receive the
 * {@code /workspaces/{workspaceSlug}} prefix via {@link WorkspaceScopedWebMvcConfiguration} so each
 * route is tenant-aware without repeating the slug in every {@code @RequestMapping} declaration.</p>
 */
@Target(TYPE)
@Retention(RUNTIME)
@Documented
@RestController
@ConditionalOnServerRole
public @interface WorkspaceScopedController {
    /**
     * Optional component name alias inherited from {@link RestController}.
     */
    @AliasFor(annotation = RestController.class, attribute = "value")
    String value() default "";
}
