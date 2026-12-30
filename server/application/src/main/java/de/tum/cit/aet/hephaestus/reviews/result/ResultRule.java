package de.tum.cit.aet.hephaestus.reviews.result;

import de.tum.cit.aet.hephaestus.reviews.model.Result;

/**
 * Who reads a stored result on a member's route. A result about how a person worked is for that person. A result about
 * the work is for each member who may open the work in its tool now. What is not known is not shown. Admins read the
 * results of Practice reviews ({@link ResultRepository#findForStaff}).
 */
final class ResultRule {
    private ResultRule() {}

    /**
     * @param result one that {@link ResultReaderRepository} found for this reader, so it is about the reader or about
     *     the work
     */
    static boolean shows(Result result, long reader, QuoteAccess work) {
        return isAbout(result, reader) || (result.getAboutAccountId() == null && work.mayOpen(result.getItemId()));
    }

    static boolean isAbout(Result result, long reader) {
        Long about = result.getAboutAccountId();
        return about != null && about == reader;
    }
}
