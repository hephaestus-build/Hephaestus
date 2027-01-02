package de.tum.cit.aet.hephaestus.reviews.runs.spi;

public interface ReviewBudget {
    boolean canRequest(long workspaceId);
}
