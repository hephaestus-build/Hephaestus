package de.tum.cit.aet.hephaestus.reviews.spi;


public interface ReviewBudget {
    boolean canRequest(long workspaceId);
}
