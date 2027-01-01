package de.tum.cit.aet.hephaestus.accounts.account.authority;

import com.fasterxml.jackson.annotation.JsonInclude;
import org.jspecify.annotations.Nullable;

/** The authorization generation when work was requested (ADR 0134 decision 8). Personal answers carry the account generation. */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record AuthorizationStamp(
        @Nullable Long workspace, @Nullable Long account) {
    public AuthorizationStamp(long workspace) {
        this(workspace, null);
    }

    public AuthorizationStamp {
        if ((workspace == null) == (account == null))
            throw new IllegalArgumentException("A stamp names one authorization generation");
        if ((workspace != null && workspace < 0) || (account != null && account < 0))
            throw new IllegalArgumentException("A generation counts from 0");
    }
}
