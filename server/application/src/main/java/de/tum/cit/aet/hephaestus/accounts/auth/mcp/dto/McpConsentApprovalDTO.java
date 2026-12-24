package de.tum.cit.aet.hephaestus.accounts.auth.mcp.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.Size;
import java.util.List;
import org.jspecify.annotations.NonNull;

/** What the account allows on the consent page. */
public record McpConsentApprovalDTO(
        @Schema(description = "The scopes that the account chose. Each one is a scope of the consent request")
        @NonNull
        @NotEmpty
        @Size(max = 16)
        List<@NotBlank String> scopes) {}
