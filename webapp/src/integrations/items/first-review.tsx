import { ArrowRightIcon, CircleSlashIcon, MessageSquareTextIcon, SparklesIcon } from "lucide-react";
import type { ReactElement, ReactNode } from "react";
import { ItemReference } from "@/integrations/items/ItemReference";

import type { MemberReviewReadiness, ProfileReviewRef } from "@/api/types.gen";
import { DetailStackLink } from "@/components/patterns/details/drawer/DetailStackLink";
import { ALL_PRACTICE_GROUPS_LEVEL } from "@/components/practice-vocabulary/practice-profile-address";
import { reviewEventPhrases } from "@/components/practice-vocabulary/review-event-defs";
import {
	shownReviewStatusDef,
	OWN_REVIEW_STATUS_DEFS,
	reviewProgressWords,
} from "@/components/practice-vocabulary/review-status-defs";
import { InlineLink } from "@/components/ui/inline-link";
import type { WorkOption } from "@/lib/work-options";

type Blocker = NonNullable<MemberReviewReadiness["blocker"]>;

export interface FirstReviewInput {
	workspaceName: string;
	/** The server's word on whether a review can run on the reader's work, and what starts one. */
	readiness: MemberReviewReadiness;
	/** A review of the reader's work that is waiting or running and has recorded nothing yet. */
	activeReview?: ProfileReviewRef;
	/** The latest finished attempt, only when it recorded no check about the reader. */
	finishedWithoutChecks?: ProfileReviewRef;
	/** Whether any review has recorded something about the reader's work. */
	reviewed: boolean;
	/** The way to the reader's AI choice; absent where they cannot change it. */
	aiChoiceLink?: (label: string) => ReactElement;
	/** The way to ask for a review of the reader's work; absent where they cannot ask. */
	requestReviewLink?: ReactElement;
	/** The way to Connected accounts in the reader's settings, where they link a GitHub or GitLab account. */
	connectAccountLink?: ReactElement;
	/** A workspace admin hid the reader from workspace activity. No review takes the work of a hidden member. */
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
const BLOCKERS: Record<Exclude<Blocker, "PERSON_ERASED">, BlockerCopy> = {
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

const FIRST_REVIEW_TITLE = {
	QUEUED: "Your first review is waiting to start",
	RUNNING: "Your first review is running",
	CONTINUING: "Your first review is continuing",
};

/** Where a first review stands: waiting for its start, running, or between two of its attempts. */
function firstReviewState(review: ProfileReviewRef): keyof typeof FIRST_REVIEW_TITLE {
	if (review.progress?.continuing === true) {
		return "CONTINUING";
	}
	return review.status === "QUEUED" ? "QUEUED" : "RUNNING";
}

/** What the state and the progress add to "It is on #12.": no claim the server did not make. */
function firstReviewSentences(review: ProfileReviewRef): string {
	const state = firstReviewState(review);
	const progress = reviewProgressWords(review.progress);
	if (state === "CONTINUING") {
		const retry = "The review can take several attempts if the AI provider is slow.";
		return progress === undefined ? retry : `${progress}. ${retry}`;
	}
	const status = shownReviewStatusDef(OWN_REVIEW_STATUS_DEFS, state).description;
	return progress === undefined ? status : `${status} ${progress}.`;
}

function waitingTitle(attempt?: ProfileReviewRef): string {
	if (attempt === undefined) {
		return "No review recorded for your work yet";
	}
	return attempt.status === "FAILED" || attempt.status === "CANCELLED"
		? "Your review stopped before the first check"
		: "Your review ended without a check about your work";
}

/** `NOT_ELIGIBLE` for a hidden member: no account that they connect changes it. */
const HIDDEN_MEMBER: BlockerCopy = {
	title: "Hephaestus does not review your work here",
	description: (name) =>
		`A workspace admin hid you from the activity of ${name}. Hephaestus reviews no work of a hidden member. Ask a workspace admin to show you again.`,
};

/** The first review and the actions available to this reader, as the Practice profile shows them. */
export interface FirstReviewContent {
	stage: "running" | "blocked" | "waiting";
	blocker?: Blocker;
	icon: ReactElement;
	title: string;
	description: ReactNode;
	action?: ReactElement;
	/** The facts under the description: what starts a review, and where its result appears. */
	notes?: ReactNode;
}

/**
 * A review in progress takes precedence over a blocker for future reviews.
 * After the first check, only a blocker needs an explanation.
 */
export function firstReviewContent(
	{
		workspaceName,
		readiness,
		activeReview,
		finishedWithoutChecks,
		reviewed,
		aiChoiceLink,
		requestReviewLink,
		connectAccountLink,
		hidden,
		adminLinks,
	}: FirstReviewInput,
	options: readonly WorkOption[] = [],
): FirstReviewContent | undefined {
	const { blocker } = readiness;
	// A review under way is real, so it speaks before any reason a future review would not start.
	if (activeReview !== undefined && !reviewed) {
		const { item } = activeReview;
		return {
			stage: "running",
			icon: <SparklesIcon />,
			title: FIRST_REVIEW_TITLE[firstReviewState(activeReview)],
			description: (
				<>
					It is on <ItemReference to={item.reference} level="placed" />.{" "}
					{firstReviewSentences(activeReview)} What it finds appears on your Practices page when it
					finishes.
				</>
			),
		};
	}

	if (blocker !== null && blocker !== "PERSON_ERASED") {
		const hiddenMember = blocker === "NOT_ELIGIBLE" && hidden === true;
		const copy = hiddenMember ? HIDDEN_MEMBER : BLOCKERS[blocker];
		const adminLink =
			copy.adminFix === undefined
				? undefined
				: adminLinks?.[copy.adminFix.page](copy.adminFix.label);
		return {
			stage: "blocked",
			blocker,
			icon: <CircleSlashIcon />,
			title: copy.title,
			description:
				adminLink === undefined && copy.askAdmin !== undefined
					? `${copy.description(workspaceName)} ${copy.askAdmin}`
					: copy.description(workspaceName),
			action: hiddenMember
				? undefined
				: blockerAction(blocker, copy, { aiChoiceLink, requestReviewLink, connectAccountLink }),
			notes:
				blocker === "NO_MODEL" && adminLink !== undefined ? (
					<p>Check the review model in the {adminLink}.</p>
				) : (
					blockedNotes(adminLink)
				),
		};
	}

	if (!reviewed && blocker === null) {
		const phrases = reviewEventPhrases(readiness.events, options);
		return {
			stage: "waiting",
			icon: <MessageSquareTextIcon />,
			title: waitingTitle(finishedWithoutChecks),
			description: `Hephaestus reviews your work against the practices that ${workspaceName} chose.`,
			action: (
				<InlineLink
					render={<DetailStackLink entry={ALL_PRACTICE_GROUPS_LEVEL} />}
					tone="action"
					size="sm"
				>
					See what this workspace reviews
					<ArrowRightIcon className="size-3.5 shrink-0 rtl:rotate-180" aria-hidden />
				</InlineLink>
			),
			notes: (
				<>
					{phrases.length > 0 && (
						<div className="text-start">
							<p>A review of your work can start when:</p>
							<ul className="mt-1 list-disc space-y-0.5 ps-5">
								{phrases.map((phrase) => (
									<li key={phrase}>{phrase}</li>
								))}
							</ul>
						</div>
					)}
					<p>
						Reviews also depend on workspace and practice settings. Your Practices page shows a
						feedback card when reviews find problems with the same practice in at least two pieces
						of your work.
					</p>
				</>
			),
		};
	}

	return undefined;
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
	blocker: Blocker,
	copy: BlockerCopy,
	links: Pick<FirstReviewInput, "aiChoiceLink" | "requestReviewLink" | "connectAccountLink">,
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
