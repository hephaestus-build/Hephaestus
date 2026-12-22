package de.tum.cit.aet.hephaestus.delivery.egress;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import org.springframework.modulith.NamedInterface;

/** Marks a reviewed adapter that enforces Silent Mode before external delivery writes. */
@NamedInterface(name = "spi", propagate = false)
@Target(ElementType.TYPE)
@Retention(RetentionPolicy.RUNTIME)
public @interface OutboundEgressGateway {}
