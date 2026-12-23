/**
 * What a provider adapter, or another module, implements for Connections.
 *
 * <p>Connections calls these types: the webhook receiver derives a subject and checks a signature, the inbox parses the
 * subject and calls the {@code ProviderEventHandler} of the
 * {@code EventTypeKey}, and a removal calls the adapter of its provider.
 */
@org.springframework.modulith.NamedInterface("provider")
@org.jspecify.annotations.NullMarked
package de.tum.cit.aet.hephaestus.connections.provider;
