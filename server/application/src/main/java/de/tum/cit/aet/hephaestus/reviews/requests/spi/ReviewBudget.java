package de.tum.cit.aet.hephaestus.reviews.requests.spi;

public interface ReviewBudget {
    boolean canRequest(long workspaceId);
}
