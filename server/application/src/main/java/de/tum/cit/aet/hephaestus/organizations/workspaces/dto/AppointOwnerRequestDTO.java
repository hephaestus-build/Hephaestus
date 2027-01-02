package de.tum.cit.aet.hephaestus.organizations.workspaces.dto;

import de.tum.cit.aet.hephaestus.accounts.account.validation.AccountId;
import jakarta.validation.constraints.NotNull;
import org.jspecify.annotations.NonNull;

/** The current member who becomes the owner of a workspace that has none. */
public record AppointOwnerRequestDTO(
        @NonNull @NotNull @AccountId String accountId) {}
