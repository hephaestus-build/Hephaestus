/**
 * What an instance answers before a request changes something outside. Silent mode holds the sends back. Recovery
 * asks Connections to hold provider changes when a backup stores no public address. {@link RestoreBarrierHistory} stops nothing: it says when Delivery last
 * held the sends after a restore, because what was stored before can be older than what a provider has. The interfaces
 * lie in the platform because a module that answers also uses modules that ask.
 */
@org.springframework.modulith.NamedInterface("egress")
@org.jspecify.annotations.NullMarked
package de.tum.cit.aet.hephaestus.platform.egress;
