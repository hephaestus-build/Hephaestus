package de.tum.cit.aet.hephaestus.reviews.spi;

import java.util.List;
import java.util.UUID;

public record AdmissionReceipt(List<UUID> resultIds, List<WithheldItem> withheldItems) {
    public AdmissionReceipt {
        resultIds = List.copyOf(resultIds);
        withheldItems = List.copyOf(withheldItems);
    }
}
