/**
 * The mark of a sandbox route, for the owner of each route. The package publishes it, because a {@code @NamedInterface}
 * on the annotation itself also publishes each controller that carries the mark.
 */
@NamedInterface("gateway")
@NullMarked
package de.tum.cit.aet.hephaestus.agentruns.gateway.route;

import org.jspecify.annotations.NullMarked;
import org.springframework.modulith.NamedInterface;
