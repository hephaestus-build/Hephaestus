package de.tum.cit.aet.hephaestus.aimodels.agent.catalog;

/**
 * Why a forced tool-choice test did not finish. The class only: the provider's answer is never passed on. A test that
 * did not finish leaves the model's stored result as it was.
 */
public enum ToolChoiceTestError {
    /** Hephaestus could not send the test: no agent runtime, a capacity or rule refusal, or the model changed. */
    PROBE_UNAVAILABLE,
    /** The budget that pays for the model's calls is reached, so the test was not sent. */
    BUDGET,
    /** The provider refused the connection's key. */
    AUTH,
    /** The provider did not answer in time. */
    TIMEOUT,
    /** The provider answered with an error. */
    PROVIDER_ERROR,
    /** The model accepted the required tool but answered without the call. */
    NO_CALL
}
