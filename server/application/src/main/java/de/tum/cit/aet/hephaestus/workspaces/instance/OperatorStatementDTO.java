package de.tum.cit.aet.hephaestus.workspaces.instance;

import io.swagger.v3.oas.annotations.media.Schema;
import org.jspecify.annotations.Nullable;
import org.springframework.modulith.NamedInterface;

/**
 * What the operator of this server says about itself, for every person who uses it (ADR 0125 decision 10). A null value
 * is one the operator has not set.
 *
 * @param notEmployer the operator's declaration that it is not the employer of the people who use this server. A
 *     privacy promise about the employer may appear only when it is true.
 * @param supportResources where a person finds human help: plain text, shown verbatim, whose links the client follows
 */
@NamedInterface("operator-statement")
public record OperatorStatementDTO(
        @Nullable String name,
        @Nullable String statementUrl,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) boolean notEmployer,

        @Nullable String supportResources) {}
