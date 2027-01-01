package de.tum.cit.aet.hephaestus.accounts.account.operator;

import org.jspecify.annotations.Nullable;
import org.springframework.modulith.NamedInterface;

/**
 * What the operator of this server says about itself, for every person who uses it. A null value
 * is one the operator has not set.
 *
 * @param supportResources where a person finds human help: plain text, shown verbatim, whose links the client follows
 */
@NamedInterface("operator-statement")
public record OperatorStatementDTO(
        @Nullable String name,
        @Nullable String statementUrl,
        @Nullable String supportResources) {}
