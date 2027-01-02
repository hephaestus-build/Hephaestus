package de.tum.cit.aet.hephaestus.organizations.workspaces.contract;

/**
 * A person is no longer a member of a workspace. It is published inside the transaction that ends the membership, also
 * when a recovery ends a restored one again. It tells nobody about the end.
 */
public record MembershipEndedEvent(long workspaceId, long accountId) {}
