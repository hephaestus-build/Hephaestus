package de.tum.cit.aet.hephaestus.context.queries.people;

import de.tum.cit.aet.hephaestus.organizations.workspaces.Membership.WorkspaceRole;
import jakarta.validation.constraints.NotNull;
import org.jspecify.annotations.NonNull;

public record MemberRoleDTO(@NonNull @NotNull WorkspaceRole role) {}
