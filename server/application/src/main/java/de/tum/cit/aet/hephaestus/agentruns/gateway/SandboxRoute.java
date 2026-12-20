package de.tum.cit.aet.hephaestus.agentruns.gateway;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import org.springframework.modulith.NamedInterface;

/**
 * Marks a controller whose routes a sandbox calls, so {@link AgentGatewayErrors} answers its failures. The owner of the
 * route marks it: the gateway names no controller of another owner.
 */
@Target(ElementType.TYPE)
@Retention(RetentionPolicy.RUNTIME)
@Documented
@NamedInterface(name = "gateway", propagate = false)
public @interface SandboxRoute {}
