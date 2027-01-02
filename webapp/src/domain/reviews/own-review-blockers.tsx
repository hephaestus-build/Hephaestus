import type { ReactElement } from "react";

import type { ReviewReadinessBlocker } from "@/api/types.gen";
import { definitionFor } from "@/components/patterns/status/status-def";

/** A reason that the reader can read about. A person whose data was erased has no page to read it on. */
export type OwnReviewBlocker = Exclude<ReviewReadinessBlocker, "PERSON_ERASED">;

/** What the reader can do about a reason, as far as the reader is allowed to. */
export interface OwnReviewLinks {
	/** The way to the reader's AI choice; absent where they cannot change it. */
	aiChoiceLink?: (label: string) => ReactElement;
	/** The way to ask for a review of the reader's work; absent where they cannot ask. */
	requestReviewLink?: ReactElement;
	/** The way to Connected accounts in the reader's settings, where they link a GitHub or GitLab account. */
	connectAccountLink?: ReactElement;
	/** A workspace admin hid the reader from workspace activity. Reviews record nothing about a hidden member. */
	hidden?: boolean;
	/**
	 * Links to settings that can unblock reviews. Omit these for members without admin access.
	 */
	adminLinks?: Record<AdminFix, (label: string) => ReactElement>;
}

/** The admin page that removes a blocker: the setup summary, or the review scope it does not show. */
type AdminFix = "setupSummary" | "reviewScope";

interface BlockerCopy {
	title: string;
	description: (workspaceName: string) => string;
	/** The label of the way to the AI choice, for a reason the reader can change there. */
	aiChoice?: string;
	/** Where a workspace admin removes this reason, and the link's label in "You can change this in …". */
	adminFix?: { page: AdminFix; label: string };
	/** What a reader who cannot remove the reason does instead; an admin gets the link in its place. */
	askAdmin?: string;
}

/** Why no review runs on the reader's work, in the order the server picks the first that applies. */
const BLOCKERS: Record<OwnReviewBlocker, BlockerCopy> = {
	WORKSPACE_INACTIVE: {
		title: "Reviews are paused in this workspace",
		description: (name) => `A workspace admin can reactivate ${name} to resume reviews.`,
	},
	REVIEWS_OFF: {
		title: "Practice reviews are off here",
		description: (name) =>
			`Hephaestus cannot review your work while practice reviews are off in ${name}.`,
		adminFix: { page: "setupSummary", label: "setup summary" },
		askAdmin: "Ask a workspace admin to turn reviews on.",
	},
	ON_REQUEST_ONLY: {
		title: "Reviews here start only on request",
		description: (name) =>
			`You or a workspace admin can request a review of eligible work in ${name}.`,
		adminFix: { page: "setupSummary", label: "setup summary" },
	},
	OUTSIDE_REVIEW_SCOPE: {
		title: "Your work is outside the review scope",
		description: (name) => `The review scope for ${name} does not include your work.`,
		adminFix: { page: "reviewScope", label: "review scope" },
	},
	NOT_ELIGIBLE: {
		title: "Hephaestus cannot match your work to you here yet",
		description: (name) =>
			`${name} reviews only work that it can match to a member. Connect the account this workspace uses, or ask a workspace admin.`,
	},
	NO_AI: {
		title: "Hephaestus does not review your work here",
		description: () => "You chose No AI. You can still read your existing feedback.",
		aiChoice: "Change your AI choice",
	},
	NO_IN_HOUSE_MODEL: {
		title: "No in-house model reviews your work here yet",
		description: (name) =>
			`You chose In-house. ${name} has no in-house model ready for practice reviews.`,
		adminFix: { page: "setupSummary", label: "setup summary" },
		askAdmin: "Ask a workspace admin for one, or change your AI choice.",
		aiChoice: "Change your AI choice",
	},
	NO_MODEL: {
		title: "No review model is ready for your work",
		description: (name) =>
			`Practices that need a model cannot review your work in ${name} right now. In a personal workspace, check your AI choice.`,
		adminFix: { page: "setupSummary", label: "setup summary" },
	},
	NO_PRACTICE: {
		title: "No practice here reviews your work yet",
		description: () =>
			"A workspace admin needs to choose at least one practice that applies to individual work.",
		adminFix: { page: "setupSummary", label: "setup summary" },
	},
};

/** `NOT_ELIGIBLE` for a hidden member: no account that they connect changes it. */
const HIDDEN_MEMBER: BlockerCopy = {
	title: "You are hidden from workspace activity",
	description: (name) =>
		`A workspace admin hid you in ${name}. Reviews record nothing about you while you are hidden. Ask a workspace admin to show you again.`,
};

/** Why no review of the reader's work starts, with what the reader can do about it. */
export interface BlockedReview {
	title: string;
	description: string;
	action?: ReactElement;
	/** Where a workspace admin changes it. */
	notes?: ReactElement;
}

/** A server can name a reason that this build does not know. */
const OTHER_REASON: BlockerCopy = {
	title: "Reviews of your work do not start now",
	description: (name) => `Ask a workspace admin of ${name} for the reason.`,
};

export function blockedReview(
	blocker: OwnReviewBlocker,
	workspaceName: string,
	{ hidden, adminLinks, ...links }: OwnReviewLinks,
): BlockedReview {
	const hiddenMember = blocker === "NOT_ELIGIBLE" && hidden === true;
	const copy = hiddenMember ? HIDDEN_MEMBER : definitionFor(BLOCKERS, blocker, OTHER_REASON);
	const adminLink =
		copy.adminFix === undefined ? undefined : adminLinks?.[copy.adminFix.page](copy.adminFix.label);
	return {
		title: copy.title,
		description:
			adminLink === undefined && copy.askAdmin !== undefined
				? `${copy.description(workspaceName)} ${copy.askAdmin}`
				: copy.description(workspaceName),
		action: hiddenMember ? undefined : blockerAction(blocker, copy, links),
		notes:
			blocker === "NO_MODEL" && adminLink !== undefined ? (
				<p>Check the review model in the {adminLink}.</p>
			) : (
				blockedNotes(adminLink)
			),
	};
}

/** What a blocked first run adds under its description, or nothing. */
function blockedNotes(adminLink: ReactElement | undefined): ReactElement | undefined {
	if (adminLink === undefined) {
		return;
	}
	return <p>You can change this in the {adminLink}.</p>;
}

/** The way out of a blocker that the reader can act on: a review request, an account, or their AI choice. */
function blockerAction(
	blocker: OwnReviewBlocker,
	copy: BlockerCopy,
	links: Pick<OwnReviewLinks, "aiChoiceLink" | "requestReviewLink" | "connectAccountLink">,
): ReactElement | undefined {
	if (blocker === "ON_REQUEST_ONLY") {
		return links.requestReviewLink;
	}
	if (blocker === "NOT_ELIGIBLE") {
		return links.connectAccountLink;
	}
	if (copy.aiChoice === undefined || links.aiChoiceLink === undefined) {
		return undefined;
	}
	return links.aiChoiceLink(copy.aiChoice);
}
