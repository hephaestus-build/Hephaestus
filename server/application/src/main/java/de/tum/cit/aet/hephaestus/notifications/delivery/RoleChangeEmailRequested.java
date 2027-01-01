package de.tum.cit.aet.hephaestus.notifications.delivery;

import de.tum.cit.aet.hephaestus.accounts.account.event.RoleChangedEvent;

/** One recipient's email about a role change: the affected account, or an owner or instance admin who oversees it. */
public record RoleChangeEmailRequested(RoleChangedEvent change, long accountId) {}
