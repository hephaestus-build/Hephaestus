package de.tum.cit.aet.hephaestus.platform.tenancy;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Marks a repository or repository method as intentionally workspace-agnostic.
 *
 * <p>Effects:
 * <ul>
 *   <li>Architecture tests skip workspace-filter validation for annotated elements.</li>
 *   <li>On a method, {@link de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnosticAspect} opens a
 *       {@code TenancyBypass} scope for the duration of the call, so
 *       {@code WorkspaceStatementInspector} does not flag the emitted SQL. On a type, the marker opens no
 *       bypass (ADR 0077, decision 5).</li>
 * </ul>
 *
 * <p><b>When to use:</b>
 *
 * <ul>
 *   <li>Lookup tables (ProviderUserRepository)</li>
 *   <li>Sync operations that find by external GitHub ID</li>
 *   <li>Cross-workspace queries for admin operations</li>
 * </ul>
 *
 * <p>Without the method-level annotation, the inspector throws {@code TenancyViolationException}
 * when it detects an unscoped query.
 */
@Target({ElementType.TYPE, ElementType.METHOD})
@Retention(RetentionPolicy.RUNTIME)
@Documented
public @interface WorkspaceAgnostic {
    /** Reason why this is intentionally workspace-agnostic. */
    String value();
}
