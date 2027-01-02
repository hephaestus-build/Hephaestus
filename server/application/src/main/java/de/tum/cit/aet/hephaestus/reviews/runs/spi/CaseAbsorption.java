package de.tum.cit.aet.hephaestus.reviews.runs.spi;

/** Remove private cases after locking the reviews of the absorbed account and before changing check attribution. */
public interface CaseAbsorption {
    void eraseOwnedCases(long accountId);

    boolean hasOwnedCases(long accountId);
}
