import type { FollowedItemTrace, Problem as RecordedProblem, ReviewDetail } from "@/api/types.gen";
import { definitionFor } from "@/components/patterns/status/status-def";
import { codeCitationLocator } from "@/domain/evidence/evidence-source-defs";
import { REVIEW_ORIGIN_DEFS } from "@/domain/reviews/review-origin-defs";
import { reviewStopReasonSentence } from "@/domain/reviews/review-status-defs";
import {
	isOpen,
	reviewCost,
	type Check,
	type LiveReviewData,
	type Problem,
	type ReviewState,
	type Selection,
	type WorkflowRun,
} from "./live-review";

/** One workflow run of the review, as its trace supplies it. */
export interface RecordedRun {
	run: WorkflowRun;
	/** Where each check stands, by the target that it has in the run. */
	checks: ReadonlyMap<string, Pick<Check, "state" | "outcome" | "reason"> & { name: string }>;
	/**
	 * The history of the run was not read. Without it, a practice without a recorded outcome would
	 * read as waiting or skipped.
	 */
	unread?: boolean;
}

/** A read of the runs failed. */
export interface RunsFailure {
	/** Every run was read before, so the page shows the last state of each one. */
	read: boolean;
	error: unknown;
	pending: boolean;
	onRetry: () => void;
}

/** The workflow runs of a review, as their traces supply them. */
export interface ReviewRuns {
	runs: readonly RecordedRun[];
	failure?: RunsFailure;
	/** How many runs have a history that the reader cannot open: it expired, was deleted, or is refused. */
	unavailable: number;
	/** The live connection dropped. The runs show their last state. */
	reconnecting: boolean;
	/** The run through which the reader may stop the review. */
	stoppable?: string;
}

export interface RecordedResult {
	summary: string | null;
	problems: readonly RecordedProblem[];
}

const REVIEW_STATES = new Map<string, ReviewState>([
	["QUEUED", "queued"],
	["RUNNING", "running"],
	["COMPLETE", "finished"],
	["PARTIAL", "partial"],
	["FAILED", "failed"],
	["CANCELLED", "stopped"],
]);

function problem(recorded: RecordedProblem): Problem {
	const cited = recorded.citations.find((citation) => citation.path !== null);
	let place: string | undefined;
	if (cited?.path != null) {
		place =
			cited.startLine === null
				? cited.path
				: codeCitationLocator({
						path: cited.path,
						startLine: cited.startLine,
						endLine: cited.endLine ?? undefined,
					});
	}
	return {
		id: recorded.id,
		summary: recorded.summary,
		nextStep: recorded.nextStep ?? undefined,
		place,
		evidence: recorded.citations.find((citation) => citation.piece !== null)?.piece ?? undefined,
	};
}

function reviewState(status: string, stopping: boolean, runs: readonly WorkflowRun[]) {
	const state =
		REVIEW_STATES.get(status) ??
		// A status that this build does not know: the runs say whether the review still works.
		(runs.some((run) => isOpen(run.state)) ? "running" : "finished");
	return stopping && (state === "queued" || state === "running") ? "stopping" : state;
}

function shortVersion(version: string | null | undefined) {
	if (version == null || version === "") {
		return;
	}
	// The server's key of a change is `change:v1:<base>:<head>:<digest>`. Its head is the
	// commit that was reviewed. Every other key with colons, and the digest of a document, means
	// nothing to a reader.
	const commit = /^(?:change:v1:[^:]*:)?(?<commit>[0-9a-f]{40})(?::|$)/u.exec(version)?.groups
		?.commit;
	return commit?.slice(0, 7) ?? (/:|^[0-9a-f]{64}$/u.test(version) ? undefined : version);
}

export interface LiveReviewInput {
	review: ReviewDetail | FollowedItemTrace;
	runs: readonly RecordedRun[];
	/** The recorded checks that the page has read, by their identifier. */
	checks: ReadonlyMap<string, RecordedResult>;
	/** Where the feedback of the review went, one sentence for each destination that has one. */
	feedback?: readonly string[];
}

export function liveReview({
	review,
	runs: recordedRuns,
	checks: recorded,
	feedback = [],
}: LiveReviewInput): LiveReviewData {
	const own = "review" in review;
	const runs = recordedRuns.map(({ run }) => run);
	const checks = recordedRuns.flatMap(({ run, checks: states, unread = false }) =>
		review.outcomes
			.filter((target) => target.run === run.id)
			.map((target): Check => {
				const state = states.get(target.target);
				const result = target.checkId === undefined ? undefined : recorded.get(target.checkId);
				return {
					id: `${run.id}/${target.target}`,
					run: run.id,
					practice: String(target.practiceId),
					practiceName: state?.name ?? target.practiceName ?? "Practice",
					state: state?.state ?? "queued",
					outcome: state?.outcome,
					summary: result?.summary ?? undefined,
					reason: state?.reason,
					problems: result?.problems.map(problem) ?? [],
					step: target.target,
					checkId: target.checkId,
				};
			})
			.filter((check) => check.outcome !== undefined || !unread),
	);
	const record = own ? review.review : review;
	const starts = runs.flatMap((run) => (run.span ? [run.span.start] : []));
	const version = shortVersion(record.itemVersion);
	return {
		work: review.item.reference,
		personal: own,
		version: version === undefined ? undefined : `Reviewed version ${version}`,
		startedBy: { cause: definitionFor(REVIEW_ORIGIN_DEFS, record.origin).label },
		state: reviewState(review.live.status, review.live.stopping, runs),
		reason:
			review.live.stopReason === undefined
				? undefined
				: reviewStopReasonSentence(review.live.stopReason),
		feedback: feedback.length > 0 ? feedback : undefined,
		queuedAt: own ? review.review.createdAt : review.orderedAt,
		startedAt: starts.length > 0 ? new Date(Math.min(...starts)) : undefined,
		endedAt: record.completedAt ?? undefined,
		...reviewCost(runs),
		tokens: runs.reduce((sum, run) => sum + (run.tokens ?? 0), 0),
		runs,
		checks,
	};
}

/** The open run, check or step as one value of the address. */
export function selectionAddress(selected: Selection | undefined) {
	switch (selected?.kind) {
		case "run":
		case "check": {
			return { step: selected.id };
		}
		case "step": {
			return { step: `${selected.run}/${selected.id}` };
		}
		case undefined: {
			return {};
		}
	}
}

export function selectionAt(
	review: Pick<LiveReviewData, "runs" | "checks">,
	{ step: value }: { step?: string },
): Selection | undefined {
	if (value !== undefined) {
		if (review.checks.some((check) => check.id === value)) {
			return { kind: "check", id: value };
		}
		const run = review.runs.find((item) => value === item.id || value.startsWith(`${item.id}/`));
		if (run) {
			return value === run.id
				? { kind: "run", id: run.id }
				: { kind: "step", run: run.id, id: value.slice(run.id.length + 1) };
		}
	}
	return undefined;
}
