/**
 * What holds back Connections: the silent mode, which it asks before it replaces a token, the public address, which
 * decides whether it may change something at a provider and which webhooks there are its own, and the last restore,
 * which it asks before it ends a connection. Operations answers the first two and Delivery the third.
 */
@org.jspecify.annotations.NullMarked
package de.tum.cit.aet.hephaestus.connections.egress;
