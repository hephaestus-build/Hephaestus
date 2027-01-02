package de.tum.cit.aet.hephaestus.reviews.checks.spi;

import com.fasterxml.jackson.annotation.JsonValue;
import java.util.Arrays;
import java.util.Set;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;

public enum CandidateRefusal {
    MALFORMED_CANDIDATE("malformed_candidate"),
    OUTCOME_PROBLEM_MISMATCH("outcome_problem_mismatch"),
    WARRANT_OUTCOME_MISMATCH("warrant_outcome_mismatch"),
    CHECK_CITATIONS_REQUIRED("result_citations_required"),
    MET_COVERAGE_INCOMPLETE("met_coverage_incomplete"),
    COVERAGE_INCONSISTENT("coverage_inconsistent"),
    EXAMPLE_OUTCOME_MISMATCH("example_outcome_mismatch"),
    /** Admission leaves out such an example and refuses nothing for it; reviews of older servers stored this reason. */
    EXAMPLE_OVERLAPS_PROBLEM("example_overlaps_problem"),
    BASIS_CITATION_OUT_OF_RANGE("basis_citation_out_of_range"),
    DUPLICATE_PROBLEM_KEY("duplicate_problem_key"),
    BASIS_STATE_UNSUPPORTED("basis_state_unsupported"),
    BASIS_REVISION_UNSUPPORTED("basis_revision_unsupported"),
    QUOTE_UNVERIFIED("quote_unverified"),
    SOURCE_UNAVAILABLE("source_unavailable"),
    BASIS_WITNESS_MISSING("basis_witness_missing"),
    /** No check refuses for this reason now; reviews of older servers stored it. */
    DUTY_QUOTE_UNVERIFIED("duty_quote_unverified"),
    /** No check refuses for this reason now; reviews of older servers stored it. */
    CONSULTED_SOURCE_UNREAD("consulted_source_unread"),
    /** No check refuses for this reason now; reviews of older servers stored it. */
    ABSENCE_NOT_SEARCHED("absence_not_searched"),
    /** No check refuses for this reason now; reviews of older servers stored it. */
    ABSENCE_HITS_UNEXPLAINED("absence_hits_unexplained"),
    /** No check refuses for this reason now; reviews of older servers stored it. */
    ABSENCE_UNBOUNDED("absence_unbounded"),
    UNDECLARED_SOURCE_CITED("undeclared_source_cited"),
    UNFINISHED_RUN_CITED("unfinished_run_cited"),
    CITATION_ELEMENT_UNRESOLVED("citation_element_unresolved"),
    /** No check refuses for this reason now; reviews of older servers stored it. */
    MET_ON_INCOMPLETE_CAPTURE("met_on_incomplete_capture"),
    /** No check refuses for this reason now; reviews of older servers stored it. */
    PROBLEM_UNCONFIRMED("problem_unconfirmed");

    private static final Set<String> WIRE_VALUES =
            Arrays.stream(values()).map(CandidateRefusal::wireValue).collect(Collectors.toUnmodifiableSet());

    private final String wireValue;

    CandidateRefusal(String wireValue) {
        this.wireValue = wireValue;
    }

    @JsonValue
    public String wireValue() {
        return wireValue;
    }

    /** The stored reasons of every candidate refusal. */
    public static Set<String> wireValues() {
        return WIRE_VALUES;
    }

    /** Whether {@code reason} is the stored reason of a candidate refusal. */
    public static boolean isWireValue(@Nullable String reason) {
        return reason != null && WIRE_VALUES.contains(reason);
    }
}
