/**
 * What an instance answers before a request changes something outside. Silent mode holds the sends back. The public
 * address says whether this installation may change a provider and which webhooks there are its own. Operations answers
 * both, from the settings of an instance admin. {@link RestoreBarrierHistory} stops nothing: it says when Delivery last
 * held the sends after a restore, because what was stored before can be older than what a provider has. The interfaces
 * lie in the platform because a module that answers also uses modules that ask.
 */
@org.springframework.modulith.NamedInterface("egress")
@org.jspecify.annotations.NullMarked
package de.tum.cit.aet.hephaestus.platform.egress;
