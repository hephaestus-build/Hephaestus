package de.tum.cit.aet.hephaestus.accounts.clients.authorization.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.List;

/** What the account allows on the consent page. */
public record McpConsentApprovalDTO(
        @Schema(description = "The scopes that the account chose. Each one is a scope of the consent request")
        @NotNull
        @Size(min = 1, max = 16)
        List<@NotBlank String> scopes) {}
