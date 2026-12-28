import {
	CircleAlertIcon,
	CircleCheckIcon,
	CircleDashedIcon,
	CircleSlashIcon,
	ClockIcon,
	EyeOffIcon,
	HourglassIcon,
	LoaderIcon,
	PackageXIcon,
	StepForwardIcon,
	TimerOffIcon,
} from "lucide-react";

import type {
	FeedbackAfterReview,
	ReviewJob,
	ReviewPractice,
	ReviewProgress,
	ReviewStage,
	ReviewRef,
	ReviewSummary,
} from "@/api/types.gen";

import {
	definitionFor,
	type StatusDef,
	type StatusDefs,
} from "@/components/patterns/status/status-def";

import { BOT_REVIEW_REFUSAL_SENTENCE } from "./bot-review-refusal";

export function feedbackPending(feedback: FeedbackAfterReview | null | undefined): boolean {
	return feedback?.work === "PENDING" || feedback?.personal === "PENDING";
}

export type ReviewStatus = ReviewRef["status"];
/** A review status that this build names, and the ones that a filter can ask for. */
export type KnownReviewStatus = keyof typeof REVIEW_STATUS_DEFS;
export type ReviewStopReason = NonNullable<ReviewSummary["stopReason"]>;
export type ReviewPracticeStatus = ReviewPractice["status"];
export type ReviewJobStatus = ReviewJob["status"];
export type ReviewJobProcessingStatus = ReviewJob["processingStatus"];

// Review status describes execution; result outcomes and feedback delivery are separate facts.
export const REVIEW_STATUS_DEFS = {
	QUEUED: {
		label: "Queued",
		icon: ClockIcon,
		badgeVariant: "secondary",
		description:
			"Waiting to start: for capacity, for room for its sandbox, for the workspace’s AI budget, or for a retry.",
	},
	RUNNING: {
		label: "Running",
		icon: LoaderIcon,
		badgeVariant: "secondary",
		description: "Being run now. Observations appear as it finishes.",
	},
	COMPLETE: {
		label: "Complete",
		icon: CircleCheckIcon,
		badgeVariant: "success",
		description: "It ran to the end. Whether it found or sent anything is a separate question.",
	},
	PARTIAL: {
		label: "Partial",
		icon: CircleDashedIcon,
		badgeVariant: "warning",
		description: "Its observations cover only the work it reached.",
	},
	FAILED: {
		label: "Failed",
		icon: CircleAlertIcon,
		badgeVariant: "destructive",
		description: "It stopped on an error. Observations it recorded before then still stand.",
	},
	CANCELLED: {
		label: "Cancelled",
		icon: CircleSlashIcon,
		badgeVariant: "outline",
		description: "It was stopped before it finished.",
	},
} satisfies StatusDefs<string>;

/**
 * How a review ended, as the developer's own surfaces read it. Those surfaces carry no stop reason,
 * so each sentence must hold for every reason. A partial review may have run to the end with a
 * practice failed or withheld, or may predate a record of what it covered, so it names only scope.
 */
export const OWN_REVIEW_STATUS_DEFS = {
	QUEUED: {
		label: "Waiting",
		icon: ClockIcon,
		badgeVariant: "secondary",
		description:
			"The review has not started yet. It waits for capacity, the workspace’s AI budget, or a retry.",
	},
	RUNNING: {
		label: "Running",
		icon: LoaderIcon,
		badgeVariant: "secondary",
		description: "The review is running. What it records appears as it finishes.",
	},
	COMPLETE: {
		label: "Completed",
		icon: CircleCheckIcon,
		badgeVariant: "success",
		description: "The review ran to the end. Whether it found anything is a separate question.",
	},
	PARTIAL: {
		label: "Partial",
		icon: CircleDashedIcon,
		badgeVariant: "warning",
		description: "The review’s observations cover only the work it reached.",
	},
	FAILED: {
		label: "Failed",
		icon: CircleAlertIcon,
		badgeVariant: "destructive",
		description: "The review stopped before it finished. What it recorded up to then still stands.",
	},
	CANCELLED: {
		label: "Cancelled",
		icon: CircleSlashIcon,
		badgeVariant: "outline",
		description: "The review was stopped before it finished.",
	},
} satisfies StatusDefs<string>;

/**
 * What a partial review's results cover, beside the recorded stop reason that says why. A partial
 * review may have stopped early or run to the end with a practice failed or withheld, so this names
 * only the scope and never the cause.
 */
export const PARTIAL_REVIEW_SCOPE = {
	ITEM: "Its observations and feedback cover only the practices it reviewed.",
	SCAN: "Its observations cover only the work it reached.",
	TRIAL: "The trial report includes only the answers Hephaestus accepted.",
} satisfies Record<string, string>;

/** What a partial review covers; a review kind that this build does not know names no scope. */
export function partialReviewScope(kind: ReviewRef["kind"]): string | undefined {
	return definitionFor(PARTIAL_REVIEW_SCOPE, kind, undefined);
}

export function isActiveReview(status: ReviewStatus): boolean {
	return status === "QUEUED" || status === "RUNNING";
}

/** Why a review stopped, as the server recorded it. */
export const REVIEW_STOP_REASON_SENTENCES = {
	TIMED_OUT: "It ran past the time it is allowed and was stopped.",
	EXECUTION_FAILED: "Running the review failed.",
	PREPARATION_FAILED: "Preparing the review failed.",
	PROCESSING_FAILED: "Processing the review’s output failed.",
	PERSON_DATA_ERASED: "A person’s data was erased.",
	STALE_ROLLOUT_REVISION: "Review settings changed while it waited.",
	CANCELLED_BY_ADMIN: "A workspace admin cancelled it.",
	REPLACED: "A newer review of the work measures what this one did not.",
	LEGACY_FAILURE: "It was cancelled before Hephaestus recorded why.",
	EXECUTION_INCOMPLETE: "The review did not record an observation for every selected practice.",
	COMPOSITION_UNCONFIRMED:
		"The observations are kept, but we could not confirm where the feedback went.",
	PROVIDER_UNAVAILABLE: "The AI provider was unavailable or rate-limited for too long.",
	EVIDENCE_TOO_LARGE: "The work’s evidence was larger than a review can read.",
	SOURCES_MOVED:
		"Something its practices read changed before they started, so Hephaestus measures them again.",
	NOT_RUN: "Hephaestus did not get to every practice, so it measures the rest again.",
	AUTHORITY_CHANGED:
		"Something changed while it ran, so it stopped. A later review can measure the rest.",
	PRACTICES_DISABLED:
		"Practice reviews were turned off while it ran, so it stopped. A later review can measure the rest.",
	RESULT_WITHHELD: "Its candidate observations were withheld.",
	READINESS_REFUSED: "Something the review needs was not ready.",
	SUSPECT_LISTING: "The file listing changed too much to trust, so files were not removed.",
	BUDGET: "The review’s budget was used up.",
	USAGE_UNVERIFIABLE: "We could not verify the cost of earlier model calls, so the review stopped.",
	DEADLINE: "The review did not finish before its deadline.",
	CANCELLED: "It was cancelled.",
	ENUMERATION_FAILED: "Listing the repository’s files failed.",
	ENUMERATION_LIMIT: "The repository has more files than one review can list.",
	NO_SCAN_PRACTICES: "No practice is set up to review repositories.",
	MODEL_CHANGED: "The assigned AI model changed while it ran.",
	MODEL_UNAVAILABLE: "The assigned AI model was unavailable.",
	ERROR: "It stopped on an error.",
	LEGACY_SCOPE_UNKNOWN: "It ran before Hephaestus recorded what it covered.",
	ENGINE_CHANGED: "Hephaestus was updated before the review finished.",
	CONTRACT_CHANGED: "Hephaestus was upgraded while it waited, so it stopped.",
	NO_SANDBOX_ROOM: "Hephaestus had no room to run this review in time.",
	TEAM_AI_NOT_PERMITTED: "AI review of team work is not allowed in this workspace.",
	PERSON_ATTRIBUTION_UNKNOWN:
		"Hephaestus could not confirm whose data this work holds, so it did not review it.",
	WORKFLOW_FAILED:
		"The practice’s workflow has a fault. It did not start, stopped on an error or gave no result.",
	EVIDENCE_NOT_READ: "The review did not read a source that this practice needs.",
	LINKED_WORK_NOT_ACCESSIBLE:
		"It needs an issue in another repository that Hephaestus did not read.",
	CALL_UNKNOWN: "Hephaestus could not confirm a model call after a retry.",
} satisfies Record<string, string>;

/** Why a review stopped, or that the reason is one this build does not know. */
export function reviewStopReasonSentence(reason: ReviewStopReason): string {
	return definitionFor(
		REVIEW_STOP_REASON_SENTENCES,
		reason,
		"It stopped for a reason that this version of Hephaestus does not recognize.",
	);
}

/** The wire values of the server's `CandidateRefusal`; each withholds an observation that failed that check. */
const CANDIDATE_REFUSALS = [
	"malformed_candidate",
	"outcome_problem_mismatch",
	"warrant_outcome_mismatch",
	"result_citations_required",
	"met_coverage_incomplete",
	"coverage_inconsistent",
	"example_outcome_mismatch",
	"example_overlaps_problem",
	"basis_citation_out_of_range",
	"duplicate_problem_key",
	"basis_state_unsupported",
	"basis_revision_unsupported",
	"quote_unverified",
	"source_unavailable",
	"basis_witness_missing",
	"duty_quote_unverified",
	"consulted_source_unread",
	"absence_not_searched",
	"absence_hits_unexplained",
	"absence_unbounded",
	"undeclared_source_cited",
	"unfinished_run_cited",
	"citation_element_unresolved",
	"met_on_incomplete_capture",
	"problem_unconfirmed",
] as const;

const CANDIDATE_REFUSAL_SENTENCE =
	"The candidate observation failed one of Hephaestus’s checks, so it was not recorded.";

const REVIEW_WITHHELD_REASON_SENTENCES: Readonly<Record<string, string>> = {
	...REVIEW_STOP_REASON_SENTENCES,
	...Object.fromEntries(CANDIDATE_REFUSALS.map((code) => [code, CANDIDATE_REFUSAL_SENTENCE])),
	RESULT_WITHHELD: CANDIDATE_REFUSAL_SENTENCE,
	EXECUTION_FAILED: "The review gave no usable answer for this practice.",
	BUDGET: "A budget limit stopped the review of this practice.",
	BOT_AUTHOR: BOT_REVIEW_REFUSAL_SENTENCE,
	BOT_REVIEWER: BOT_REVIEW_REFUSAL_SENTENCE,
	ROLE_UNAVAILABLE:
		"Not reviewed: nobody whom Hephaestus may review here holds the role that this practice is about.",
	CONSENT_WITHHELD:
		"Not reviewed: consent to read this work is missing. It says nothing about the work.",
	ROLE_AMBIGUOUS:
		"More than one eligible person holds the role that this practice is about, and Hephaestus does not guess which one.",
	OUTSIDE_REVIEW_SCOPE: "This work or this person is outside the workspace’s review scope.",
	CHECKS_PENDING:
		"Not reviewed yet: this practice needs the checks of this commit, and they had not finished.",
	CHECKS_AWAITING_APPROVAL:
		"Not reviewed yet: the checks of this commit wait for a maintainer to approve their workflows.",
	NO_CHECKS_REPORTED:
		"Not reviewed: this practice needs the checks of this commit, and none were reported.",
	PRACTICE_STOPPED: "Not reviewed: an admin stopped this practice before the review started.",
	MODEL_UNAVAILABLE: "This practice could not run because no review model was available.",
	MODEL_PURPOSE_UNKNOWN:
		"Not reviewed: this practice needs a kind of model that this version of Hephaestus does not know. It says nothing about the work.",
	WORKSPACE_INACTIVE: "The workspace was not active when the candidate observation arrived.",
	VERSION_UNAVAILABLE: "The submitted version that it reviewed is no longer available.",
	COPY_AUTHORITY_UNAVAILABLE:
		"Hephaestus could not confirm the record of whose data this review copied, so the candidate observation was not recorded.",
	LEGACY_AMBIGUOUS_RESULTS:
		"This review keeps several historical observations for the same practice and work without choosing one as its answer.",
	LEGACY_REUSE_UNBOUND:
		"This review referred to an earlier observation that could not be identified exactly.",
	source_contract_unsupported:
		"Hephaestus cannot use this practice’s evidence settings for this work. Ask a workspace admin to check them.",
	item_capability_unsupported:
		"Hephaestus cannot use this practice’s Review on or About settings for this kind of work. Ask a workspace admin to check them.",
};

export function reviewReasonSentence(code: string | null): string | undefined {
	return code !== null && Object.hasOwn(REVIEW_WITHHELD_REASON_SENTENCES, code)
		? REVIEW_WITHHELD_REASON_SENTENCES[code]
		: undefined;
}

/** Where one practice stands inside one review. Withheld is a decision with a reason, not an observation. */
export const REVIEW_PRACTICE_STATUS_DEFS: StatusDefs<ReviewPracticeStatus> = {
	QUEUED: {
		label: "Queued",
		icon: ClockIcon,
		badgeVariant: "secondary",
		description: "Waiting for its turn in the review.",
	},
	READY: {
		label: "Ready",
		icon: HourglassIcon,
		badgeVariant: "secondary",
		description: "Everything it reads was captured.",
	},
	RUNNING: {
		label: "Running",
		icon: LoaderIcon,
		badgeVariant: "secondary",
		description: "Being reviewed now.",
	},
	RESULT_PENDING: {
		label: "Finished",
		icon: HourglassIcon,
		badgeVariant: "secondary",
		description: "Its result follows when the review accepts it.",
	},
	DONE: {
		label: "Done",
		icon: CircleCheckIcon,
		badgeVariant: "success",
		description: "Its review finished. Hephaestus recorded each observation or refused it.",
	},
	WITHHELD: {
		label: "Withheld",
		icon: EyeOffIcon,
		badgeVariant: "warning",
		description: "It was not reviewed, for the recorded reason. This is not an observation.",
	},
	FAILED: {
		label: "Failed",
		icon: CircleAlertIcon,
		badgeVariant: "destructive",
		description: "Reviewing it failed. It recorded no observation.",
	},
};

export const REVIEW_JOB_STATUS_DEFS: StatusDefs<ReviewJobStatus> = {
	QUEUED: {
		label: "Queued",
		icon: ClockIcon,
		badgeVariant: "secondary",
		description: "Waiting for capacity.",
	},
	RUNNING: {
		label: "Running",
		icon: LoaderIcon,
		badgeVariant: "secondary",
		description: "Running now.",
	},
	COMPLETED: {
		label: "Completed",
		icon: CircleCheckIcon,
		badgeVariant: "success",
		description: "It ran to the end.",
	},
	FAILED: {
		label: "Failed",
		icon: CircleAlertIcon,
		badgeVariant: "destructive",
		description: "It stopped on an error.",
	},
	TIMED_OUT: {
		label: "Timed out",
		icon: TimerOffIcon,
		badgeVariant: "destructive",
		description: "It ran past the time it is allowed and was stopped.",
	},
	CANCELLED: {
		label: "Cancelled",
		icon: CircleSlashIcon,
		badgeVariant: "outline",
		description: "It was stopped before it finished.",
	},
};

/** Whether one job's output was processed into results. Processing never proves delivery. */
export const REVIEW_JOB_PROCESSING_DEFS: StatusDefs<ReviewJobProcessingStatus> = {
	NONE: {
		label: "Nothing to process",
		icon: PackageXIcon,
		badgeVariant: "outline",
		description: "The job produced no output to process.",
	},
	PENDING: {
		label: "Awaiting processing",
		icon: ClockIcon,
		badgeVariant: "secondary",
		description: "Its output is waiting to be processed.",
	},
	DONE: {
		label: "Processed",
		icon: CircleCheckIcon,
		badgeVariant: "success",
		description: "Its output was processed. Feedback may still await approval or be withheld.",
	},
	FAILED: {
		label: "Processing failed",
		icon: CircleAlertIcon,
		badgeVariant: "destructive",
		description: "Processing its output failed.",
	},
};

/**
 * A review between two attempts. On a slow AI provider a review can take many attempts, and each ends
 * some of its practices. Between them its job waits as it would for a first start, so without this the
 * review reads as stuck. Not a status of the wire: it is a waiting review whose progress says so
 * (`ReviewProgress.continuing`).
 */
export const REVIEW_CONTINUING_DEF: StatusDef = {
	label: "Continuing",
	icon: StepForwardIcon,
	badgeVariant: "secondary",
	description:
		"An attempt finished some practices, and the review continues with the rest. A slow AI provider can take several attempts. Observations appear when the whole review finishes.",
};

export const COMPLETED_WITHOUT_TEXT: StatusDef = {
	label: "Complete, feedback not written",
	icon: CircleAlertIcon,
	badgeVariant: "warning",
	description:
		"The review finished. Hephaestus could not write the feedback. The observations still stand.",
};

/** Filters count the stored status. Only a reader who can see a writing failure sees it beside that status. */
export function shownReviewStatusDef(
	defs: StatusDefs<ReviewStatus>,
	status: ReviewStatus,
	progress?: ReviewProgress | null,
	feedback?: FeedbackAfterReview | null,
): StatusDef {
	if (
		status === "COMPLETE" &&
		(feedback?.work === "NOT_WRITTEN" || feedback?.personal === "NOT_WRITTEN")
	) {
		return COMPLETED_WITHOUT_TEXT;
	}
	return progress?.continuing === true ? REVIEW_CONTINUING_DEF : definitionFor(defs, status);
}

/** The stages in which the count of finished practices still says something the status does not. */
const SHOWS_COUNT = {
	QUEUED: true,
	CONTINUING: true,
	CHECKING: true,
	OBSERVATIONS_READY: true,
	READY: false,
	PARTLY_CHECKED: false,
	WITHHELD: false,
	FAILED: false,
	STOPPED: false,
} satisfies Record<ReviewStage, boolean>;

/**
 * "76 of 200 practices finished", with a result or a recorded reason, while the review is under way.
 * Nothing before an attempt finished one: "0 of 200" would read as a count that never moves.
 */
export function reviewProgressWords(
	progress: ReviewProgress | null | undefined,
): string | undefined {
	if (
		progress === null ||
		progress === undefined ||
		progress.practicesEnded === 0 ||
		!SHOWS_COUNT[progress.stage]
	) {
		return undefined;
	}
	const noun = progress.practicesTotal === 1 ? "practice" : "practices";
	return `${progress.practicesEnded} of ${progress.practicesTotal} ${noun} finished`;
}
