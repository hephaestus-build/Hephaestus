import {
	CircleCheckIcon,
	CheckIcon,
	ClockIcon,
	EyeIcon,
	FileDiffIcon,
	GitPullRequestDraftIcon,
	NetworkIcon,
	UsersIcon,
	type LucideIcon,
} from "lucide-react";
import type { OpenWork, WorkItem } from "@/api/types.gen";
import type { ActivityTone } from "./activity-tones";

export const OPEN_WORK_GROUPS = [
	"review-requested",
	"returned",
	"approved",
	"waiting",
	"drafts",
	"team-requested",
	"covered",
	"reviewed",
] as const;

export type OpenWorkGroup = (typeof OPEN_WORK_GROUPS)[number];

interface OpenWorkGroupDef {
	label: string;
	icon: LucideIcon;
	tone: ActivityTone;
	/**
	 * Whether it asks something of the person now. The rest waits on someone else and sits folded
	 * away, so a settled request never reads as work to do.
	 */
	counted: boolean;
}

/**
 * The groups of open pull requests, in the order they are read: what needs the person, then what
 * waits on others. `groupOpenWork` decides which one a pull request is in.
 */
export const OPEN_WORK_GROUP_DEFS = {
	"review-requested": {
		label: "Review requested",
		icon: EyeIcon,
		tone: "attention",
		counted: true,
	},
	returned: {
		label: "Returned to you",
		icon: FileDiffIcon,
		tone: "danger",
		counted: true,
	},
	approved: {
		label: "Approved",
		icon: CircleCheckIcon,
		tone: "success",
		counted: true,
	},
	waiting: {
		label: "Waiting for review",
		icon: ClockIcon,
		tone: "muted",
		counted: false,
	},
	drafts: {
		label: "Drafts",
		icon: GitPullRequestDraftIcon,
		tone: "muted",
		counted: false,
	},
	"team-requested": {
		label: "Requested from your team",
		icon: NetworkIcon,
		tone: "muted",
		counted: false,
	},
	covered: {
		label: "Covered by other reviewers",
		icon: UsersIcon,
		tone: "muted",
		counted: false,
	},
	reviewed: {
		label: "Reviewed by you",
		icon: CheckIcon,
		tone: "muted",
		counted: false,
	},
} as const satisfies Record<OpenWorkGroup, OpenWorkGroupDef>;

type Review = Pick<WorkItem, "reviewDecision" | "reviewers">;

const changesRequested = (work: Review): boolean =>
	work.reviewers?.some((reviewer) => reviewer.state === "CHANGES_REQUESTED") === true;

/**
 * Whether other reviewers have settled the request for now: someone other than the person
 * requested changes, or the decision is approved and someone other than the person approved. The
 * person's own entry never covers their own request. It cannot see that a provider's decision may
 * still count the person's own earlier approval; which providers and versions do is in
 * `docs/user/activity.mdx` § Troubleshooting. There is no decision where the branch requires no review,
 * or where Hephaestus has not read a merge request's approvals yet.
 */
function isCovered(work: Review, viewerId: number): boolean {
	const others = (work.reviewers ?? []).filter((reviewer) => reviewer.user.id !== viewerId);
	const approvedByOther =
		work.reviewDecision === "APPROVED" && others.some((reviewer) => reviewer.state === "APPROVED");
	return approvedByOther || others.some((reviewer) => reviewer.state === "CHANGES_REQUESTED");
}

/**
 * Approved, by the provider's decision; or, where the provider reports none, by at least one
 * approval and no request for changes.
 */
function isApproved(work: Review): boolean {
	if (work.reviewDecision !== undefined) {
		return work.reviewDecision === "APPROVED";
	}
	const reviewers = work.reviewers ?? [];
	return reviewers.some((reviewer) => reviewer.state === "APPROVED") && !changesRequested(work);
}

function isReturned(work: Pick<WorkItem, "reviewDecision" | "reviewers" | "checks">): boolean {
	return (
		work.reviewDecision === "CHANGES_REQUESTED" ||
		changesRequested(work) ||
		work.checks === "FAILURE"
	);
}

/** The groups `authoredGroup` sorts the person's own pull requests into. */
export const AUTHORED_GROUPS: ReadonlySet<OpenWorkGroup> = new Set([
	"drafts",
	"returned",
	"approved",
	"waiting",
]);

function authoredGroup(work: WorkItem): OpenWorkGroup {
	if (work.isDraft) {
		return "drafts";
	}
	if (isReturned(work)) {
		return "returned";
	}
	return isApproved(work) ? "approved" : "waiting";
}

/** A reviewer can stay listed after a verdict. A comment alone is not a verdict. */
function reviewedBy(work: Review, viewerId: number): boolean {
	const own = work.reviewers?.find((reviewer) => reviewer.user.id === viewerId);
	return own?.state === "APPROVED" || own?.state === "CHANGES_REQUESTED";
}

function requestGroup(work: Review, viewerId: number): OpenWorkGroup {
	if (reviewedBy(work, viewerId)) {
		return "reviewed";
	}
	return isCovered(work, viewerId) ? "covered" : "review-requested";
}

/**
 * One person's open pull requests by what they need, each in exactly one group and in the order
 * the server listed them. Review requests to the person split into the ones that need them, the
 * ones they already gave a verdict on, and the ones other reviewers covered. Requests to a team of
 * theirs stay apart from those. Their own pull requests split into drafts, returned, approved, and
 * the rest, waiting for review.
 */
export function groupOpenWork(
	openWork: Pick<OpenWork, "viewerId" | "reviewRequests" | "teamReviewRequests" | "pullRequests">,
): Record<OpenWorkGroup, WorkItem[]> {
	const groups: Record<OpenWorkGroup, WorkItem[]> = {
		"review-requested": [],
		returned: [],
		approved: [],
		waiting: [],
		drafts: [],
		"team-requested": [],
		covered: [],
		reviewed: [],
	};
	for (const work of openWork.reviewRequests.content) {
		groups[requestGroup(work, openWork.viewerId)].push(work);
	}
	groups["team-requested"].push(...openWork.teamReviewRequests.content);
	for (const work of openWork.pullRequests.content) {
		groups[authoredGroup(work)].push(work);
	}
	return groups;
}
