package de.tum.cit.aet.hephaestus.work.people;

import de.tum.cit.aet.hephaestus.workspaces.Membership.WorkspaceRole;
import jakarta.validation.constraints.NotNull;
import org.jspecify.annotations.NonNull;

public record MemberRoleDTO(@NonNull @NotNull WorkspaceRole role) {}
