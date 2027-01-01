package de.tum.cit.aet.hephaestus.context.commands.spi;

import org.jspecify.annotations.Nullable;

public record SummaryReceipt(String externalRef, @Nullable String url) {
    public SummaryReceipt {

        if (externalRef.isBlank()) throw new IllegalArgumentException("Summary reference is blank");
    }
}
