package de.tum.cit.aet.hephaestus.reviews.runs.checks;

import de.tum.cit.aet.hephaestus.reviews.checks.QuoteAccess;
import de.tum.cit.aet.hephaestus.reviews.checks.model.ReviewCheck;

/**
 * Who reads a stored check on a member's route. A check about how a person worked is for that person. A check about
 * the work is for each member who may open the work in its tool now. What is not known is not shown. Admins read the
 * checks of Practice reviews ({@link CheckRepository#findForStaff}).
 */
final class CheckRule {
    private CheckRule() {}

    /**
     * @param check one that {@link CheckReaderRepository} found for this reader, so it is about the reader or about
     *     the work
     */
    static boolean shows(ReviewCheck check, long reader, QuoteAccess work) {
        return isAbout(check, reader) || (check.getAboutAccountId() == null && work.mayOpen(check.getItemId()));
    }

    static boolean isAbout(ReviewCheck check, long reader) {
        Long about = check.getAboutAccountId();
        return about != null && about == reader;
    }
}
