import { isKnownValue } from "@/components/patterns/status/status-def";
import {
	OWN_REVIEW_STATUS_DEFS,
	COMPLETED_WITHOUT_TEXT,
	shownReviewStatusDef,
} from "@/components/practice-vocabulary/review-status-defs";

import type { ReviewRef } from "~/api/types.gen";
import { formatRelative } from "~/components/common/format";
import { isolatedList } from "~/lib/isolate-text";
import type {
	ReviewActivity,
	ReviewContext,
	WorkFeedback,
	ReadyContext,
	WorkspaceChoice,
} from "~/shared/review-context";
import { EXTENSION_TOO_OLD } from "~/shared/server-version";

/** What the report's one collapsed line says, and how it looks. */
export interface ReportSummary {
	text: string;
	tone: "neutral" | "progress" | "error";
	/**
	 * The one next step the line offers beside itself, when the state has one. The rest of what the
	 * reader can do is inside the opened report.
	 */
	action?: "retry" | "set-up" | "sign-in" | "finish-in-app" | "request-review";
}

export type ReportState =
	| { status: "loading" }
	| { status: "failed"; message: string }
	| ReviewContext;

export type Loadable<T> =
	| { status: "loading" }
	| { status: "error"; message: string }
	| { status: "ready"; data: T };

export interface SummaryFacts {
	state: ReportState;
	/** The reader's own feedback posted on the work. */
	feedback?: Loadable<WorkFeedback>;
	/** What the server says is happening to a review now (`reviewActivity`), if anything. */
	activity: ReviewActivity | undefined;
}

export function hasUnknownReviewStatus(context: Pick<ReadyContext, "trace">): boolean {
	const status = context.trace?.review.status;
	return status !== undefined && !isKnownValue(OWN_REVIEW_STATUS_DEFS, status);
}

/** A completed request can have a date even when the reader has no observations. */
export function reviewedAt(context: Pick<ReadyContext, "trace">): string | undefined {
	const review = context.trace?.review;
	return review !== undefined &&
		(review.status === "COMPLETE" || review.status === "PARTIAL") &&
		review.completedAt != null
		? review.completedAt
		: undefined;
}

const COMMIT = /^[0-9a-f]{7,64}$/u;

export function reviewedVersion(context: Pick<ReadyContext, "trace">): string | undefined {
	const version = context.trace?.review.itemVersion ?? undefined;
	return reviewedAt(context) !== undefined && version !== undefined && COMMIT.test(version)
		? version.slice(0, 7)
		: undefined;
}

/**
 * A review status in lower case, in the server's words when it labelled this review. An older server
 * sends no label, so the web app's word stands in.
 */
function statusWord(
	review: (Pick<ReviewRef, "status"> & Partial<Pick<ReviewRef, "statusLabel">>) | undefined,
	status: string,
): string {
	const label = review?.status === status ? review.statusLabel?.text : undefined;
	return (label ?? shownReviewStatusDef(OWN_REVIEW_STATUS_DEFS, status).label).toLowerCase();
}

/** An incomplete review claims nothing about practices it could not finish. */
export function unfinishedReview(context: Pick<ReadyContext, "trace">): string | undefined {
	const review = context.trace?.review;
	const status = review?.status;
	if (
		review &&
		shownReviewStatusDef(
			OWN_REVIEW_STATUS_DEFS,
			review.status,
			null,
			review.feedbackAfterReview,
		) === COMPLETED_WITHOUT_TEXT
	) {
		return `review ${COMPLETED_WITHOUT_TEXT.label.toLowerCase()}`;
	}
	return status === "PARTIAL" || status === "FAILED" || status === "CANCELLED"
		? `review ${statusWord(review, status)}`
		: undefined;
}

function couldNotAskShort(workspaces: readonly WorkspaceChoice[]): string {
	return `Could not ask ${isolatedList(workspaces.map((workspace) => workspace.displayName))}`;
}

// No recorded receipt does not prove that the provider has no comment.
function feedbackText(feedback: WorkFeedback): string {
	const comments = feedback.comments.length;
	if (comments === 0) {
		return "No recorded comments for you";
	}
	return comments === 1 ? "1 comment for you" : `${comments} comments for you`;
}

/**
 * The report's line for every state, for every reader: what is happening to a review, the reader's
 * own comments on this work, and when a review last recorded a result. Nothing here claims more than the
 * server said — no feedback for you is not "all good", and a review is only "running" when the server
 * says so.
 */
export function summarizeReport({ state, feedback, activity }: SummaryFacts): ReportSummary {
	switch (state.status) {
		case "loading": {
			return { text: "Loading…", tone: "neutral" };
		}
		case "failed":
		case "error": {
			return { text: "We could not load", tone: "error", action: "retry" };
		}
		case "not-configured": {
			return { text: "Connect the extension to Hephaestus", tone: "neutral", action: "set-up" };
		}
		case "extension-too-old": {
			return { text: EXTENSION_TOO_OLD, tone: "error" };
		}
		case "server-too-old": {
			return { text: "This server is too old for this extension", tone: "error" };
		}
		case "signed-out": {
			return {
				text: `Sign in to ${state.instanceHost} to see it`,
				tone: "neutral",
				action: "sign-in",
			};
		}
		case "consent-required": {
			return { text: "One step left in Hephaestus", tone: "neutral", action: "finish-in-app" };
		}
		case "unsupported-page":
		case "not-found": {
			return { text: "Not available for this work", tone: "neutral" };
		}
		case "choose-workspace": {
			// With a workspace unasked, a count of the others would claim to know how many follow it.
			return {
				text:
					state.unavailable.length > 0
						? `${couldNotAskShort(state.unavailable)} · choose a workspace`
						: `Followed in ${state.candidates.length} workspaces · choose one`,
				tone: "neutral",
			};
		}
		case "ready": {
			break;
		}
	}
	const request = state.requestAllowed ? ("request-review" as const) : undefined;
	const parts: string[] = [];
	let tone: ReportSummary["tone"] = "neutral";
	if (activity !== undefined) {
		parts.push(`Review ${statusWord(state.trace?.review, activity)}`);
	}
	if (feedback?.status === "error") {
		parts.push("We could not load your comments");
		tone = "error";
	} else if (feedback?.status === "ready") {
		parts.push(feedbackText(feedback.data));
	} else if (parts.length === 0) {
		parts.push("Loading…");
	}
	// The collapsed line has no room for the full sentence, and never leave it out.
	if (state.unavailable.length > 0) {
		parts.push(couldNotAskShort(state.unavailable));
	}
	const reviewed = reviewedAt(state);
	const relative = reviewed === undefined ? undefined : formatRelative(reviewed, state.fetchedAt);
	if (relative !== undefined) {
		parts.push(`reviewed ${relative}`);
	} else if (activity === undefined && (state.trace == null || hasUnknownReviewStatus(state))) {
		parts.push("review status unavailable");
	}
	const unfinished = unfinishedReview(state);
	if (unfinished !== undefined) {
		parts.push(unfinished);
	}
	return { text: parts.join(" · "), tone, action: request };
}
