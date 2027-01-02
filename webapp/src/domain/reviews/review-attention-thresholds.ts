/**
 * The queue's oldest wait (report F1): marked in words from 30 minutes, the same wait the trace
 * calls slow. The old mark at 10 minutes sat at the course's median wait and lit up in every session.
 */
export const QUEUE_WAIT_THRESHOLDS = {
	warningSeconds: 30 * 60,
} as const;

// Require enough checks before marking a practice; small samples do not establish a pattern.
export const PRACTICE_MARKER_THRESHOLDS = {
	neverAppliesShare: 0.9,
	oftenUndecidedShare: 0.3,
	minimumResults: 20,
} as const;
