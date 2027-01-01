package de.tum.cit.aet.hephaestus.accounts.clients.mcp;

import de.tum.cit.aet.hephaestus.accounts.sessions.grants.McpScope;
import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * The HTTP handler that a workspace MCP tool stands for. The tool calls that handler's service, and its
 * {@code call} method carries the same authorization; {@code McpToolHandlerParityArchTest} compares them.
 */
@Documented
@Target(ElementType.TYPE)
@Retention(RetentionPolicy.RUNTIME)
public @interface McpToolFor {

    Class<?> controller();

    /** The handler method's name; it is unique within the controller. */
    String method();

    /**
     * The one scope that a call needs (ADR 0110 decision 14). A tool that changes something names a scope that changes.
     * A tool that reads can name one too, as trial output does (update of 2026-11-16).
     */
    McpScope scope();

    /**
     * Whether the handler is a POST only because it takes a request body, and saves nothing, as a check does. The
     * handler is then {@code @AuditExempt}, and the tool reads: it can name a scope that only reads, and repeats the
     * handler's {@code @AuditExempt}.
     */
    boolean savesNothing() default false;
}
