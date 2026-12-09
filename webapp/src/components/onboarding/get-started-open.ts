import type {
	MemberReviewReadiness,
	PracticeProfileOverview,
	WorkspaceOnboarding,
} from "@tumaet/hephaestus-sdk/generated/types.gen";
import type { GetStartedStatus } from "@/components/practice-vocabulary/get-started-status-defs";
import { openRequiredLinks } from "@/lib/onboarding-links";

/**
 * The rules that decide Get started's setup steps, from the raw facts, apart from the list's words.
 * `get-started-rows` builds the list from them.
 */

/** The member onboarding facts that the setup steps read. */
export type GetStartedOnboarding = Pick<
	WorkspaceOnboarding,
	"aiChoiceRequired" | "aiChoice" | "links"
>;

/**
 * How the reader's latest review stands. The overview's latest review is the one behind the
 * reader's newest recorded result, whatever its status, so a failed or cancelled review is one too.
 * `unknown` is a status that this client does not know: the list then claims only that it exists.
 */
export type LatestReviewOutcome = "complete" | "partial" | "unfinished" | "running" | "unknown";

/** What the overview says about the reader's first review. */
export interface GetStartedReview {
	/** Absent until a review has recorded something about the reader's work. */
	latest?: LatestReviewOutcome;
	reviewRunning: boolean;
	blocker: MemberReviewReadiness["blocker"];
}

function latestOutcome(status: string | null): LatestReviewOutcome {
	if (status === null) {
		return "unknown";
	}
	switch (status) {
		case "COMPLETE": {
			return "complete";
		}
		case "PARTIAL": {
			return "partial";
		}
		case "FAILED":
		case "CANCELLED": {
			return "unfinished";
		}
		case "QUEUED":
		case "RUNNING": {
			return "running";
		}
		default: {
			return "unknown";
		}
	}
}

/** Whether the AI choice step shows and is still open. */
function choiceStep(onboarding: GetStartedOnboarding): "open" | "done" | undefined {
	if (!onboarding.aiChoiceRequired) {
		return undefined;
	}
	return onboarding.aiChoice === undefined ? "open" : "done";
}

/**
 * The first-review step's status, or no step. The step shows only while the reader can move it: a
 * review is under way, their own work starts one, they can ask for one, or a step above removes the
 * reason. A reason that is a decision, the reader's No AI or a workspace admin's setting, leaves no
 * step: the page's first-run state says what it means, and the list does not wait for it forever.
 * A gap in setup that the reader administers, no practice or no model, is their step to take.
 * A review that failed or was cancelled leaves the step open: the next review is still to come.
 */
export function reviewStepStatus(
	review: GetStartedReview,
	onboarding: GetStartedOnboarding,
	isAdmin = false,
): GetStartedStatus | undefined {
	const { latest } = review;
	if (latest !== undefined && latest !== "unfinished" && latest !== "running") {
		return "done";
	}
	if (review.reviewRunning || latest === "running") {
		return "in-progress";
	}
	switch (review.blocker) {
		case null:
		case "ON_REQUEST_ONLY": {
			return "to-do";
		}
		case "CHOICE_REQUIRED": {
			return choiceStep(onboarding) === "open" ? "cannot-start" : "to-do";
		}
		case "NOT_ELIGIBLE": {
			return openRequiredLinks(onboarding.links).length > 0 ? "cannot-start" : undefined;
		}
		case "NO_MODEL":
		case "NO_PRACTICE": {
			return isAdmin ? "to-do" : undefined;
		}
		case "NO_AI":
		case "PERSON_ERASED":
		case "WORKSPACE_INACTIVE":
		case "REVIEWS_OFF":
		case "OUTSIDE_REVIEW_SCOPE": {
			return undefined;
		}
	}
}

/** The overview's facts about the first review, as the setup steps read them. */
export function reviewFromOverview(
	overview: Pick<PracticeProfileOverview, "latestReview" | "activeReview" | "reviewReadiness">,
): GetStartedReview | undefined {
	return overview.reviewReadiness === null
		? undefined
		: {
				latest:
					overview.latestReview === null ? undefined : latestOutcome(overview.latestReview.status),
				reviewRunning: overview.activeReview !== null,
				blocker: overview.reviewReadiness.blocker,
			};
}
