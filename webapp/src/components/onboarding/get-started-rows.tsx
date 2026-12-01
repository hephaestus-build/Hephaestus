import type { ReactElement } from "react";

import type { WorkspaceOnboarding } from "@/api/types.gen";
import { InlineLink } from "@/components/common/InlineLink";
import { combinePanelStates, type LoadState } from "@/components/common/panel-state";
import { definitionFor } from "@/components/common/status-def";
import type { FirstRunContent } from "@/components/practice-profile/ProfileFirstRun";
import { MEMBER_AI_CHOICE_DEFS } from "@/components/practice-vocabulary/data-handling-defs";
import type { TourChapterId } from "@/components/tour/tour-chapters";
import type { TourProgress } from "@/components/tour/tour-progress";
import { conversationNotice } from "@/lib/conversation-availability";
import { requiredLinks } from "@/lib/onboarding-links";

import { type GetStartedReview, reviewStepStatus } from "./get-started-open";
import type {
	GetStartedLearnRow,
	GetStartedNext,
	GetStartedSetupRow,
	GetStartedState,
	LearnProgress,
} from "./GetStarted";

/** The reader's facts that Get started is built from. Each comes from the server, except `tour`. */
export interface GetStartedFacts {
	workspaceName: string;
	onboarding: WorkspaceOnboarding;
	/**
	 * Where practices are on: the overview's facts about the first review, and what the first-run
	 * state says about them. Absent where the workspace reviews no practices.
	 */
	review?: { facts: GetStartedReview; content: FirstRunContent | undefined };
	/** Hephaestus can answer this member here: the same gate as the Ask Hephaestus button. */
	conversation: boolean;
	/** Where this account stopped in the tour, and the chapters it finished, in this browser. */
	tour: TourProgress;
}

/** The controls the rows lead to. Each is a `render` slot, so the words stay with the row. */
export interface GetStartedLinks {
	/** The page where the reader makes their AI choice and connects accounts. */
	setup: ReactElement;
	/** The page where the reader asks for a review, where reviews run only on request. */
	requestReview: ReactElement;
	/** Opens a tour chapter on the Practice profile; absent where the workspace has no practices. */
	startChapter?: (chapter: TourChapterId) => ReactElement;
	conversation: ReactElement;
}

const LEARN_CHAPTERS: readonly { chapter: TourChapterId; title: string; summary: string }[] = [
	{
		chapter: "how-it-works",
		title: "See how your work becomes feedback",
		summary: "A short tour of this page, from your work to a feedback card.",
	},
	{
		chapter: "your-profile",
		title: "Learn to read a feedback card",
		summary: "A short tour of the parts of a card and what you can do with it.",
	},
];

/**
 * The rows of Get started, in the order of the path to a first review. A row shows only where it
 * applies, and a setup row is done only when the server says that its fact is true.
 * `get-started-open` owns which steps show and how each one stands.
 */
export function getStartedRows(
	facts: GetStartedFacts,
	links: GetStartedLinks,
): { setup: GetStartedSetupRow[]; learn: GetStartedLearnRow[]; next?: GetStartedNext } {
	const setup = [
		...aiChoiceRow(facts, links.setup),
		...accountRows(facts, links.setup),
		...reviewRow(facts, links.requestReview),
	];
	const { startChapter } = links;
	const chapters =
		facts.review === undefined || startChapter === undefined
			? []
			: LEARN_CHAPTERS.map(({ chapter, title, summary }) => ({
					id: chapter,
					title,
					summary,
					render: startChapter(chapter),
					progress: chapterProgress(facts.tour, chapter),
				}));
	const conversation: GetStartedLearnRow[] = facts.conversation
		? [
				{
					id: "conversation",
					title: "Ask Hephaestus a question",
					summary: "Ask about your feedback, the practices, or your recent work.",
					render: links.conversation,
					progress: { status: "not-started" },
				},
			]
		: [];
	return { setup, learn: [...chapters, ...conversation], next: nextStep(setup, chapters) };
}

/**
 * Where a tour chapter stands for this account. A chapter the reader stopped in continues there,
 * even after they finished it once: the place is the newer fact.
 */
function chapterProgress(tour: TourProgress, chapter: TourChapterId): LearnProgress {
	const { place } = tour;
	if (place?.chapter === chapter && place.at > 1) {
		return { status: "in-progress", at: place.at, of: place.of };
	}
	return tour.done.includes(chapter) ? { status: "finished" } : { status: "not-started" };
}

/**
 * The one way on that Get started offers: the first setup step that the reader can take now; else a
 * tour chapter they stopped in; else, while setup is still open, the first chapter they have not
 * started, which fills the wait for a first review. Nothing once setup is done and no chapter waits.
 */
function nextStep(
	setup: readonly GetStartedSetupRow[],
	chapters: readonly GetStartedLearnRow[],
): GetStartedNext | undefined {
	for (const row of setup) {
		if (row.status !== "done" && row.continueTo !== undefined) {
			return { about: row.title, render: row.continueTo };
		}
	}
	for (const row of chapters) {
		if (row.progress.status === "in-progress") {
			return {
				about: `${row.title}, step ${row.progress.at} of ${row.progress.of}`,
				render: row.render,
			};
		}
	}
	if (setup.every((row) => row.status === "done")) {
		return undefined;
	}
	const unstarted = chapters.find((row) => row.progress.status === "not-started");
	return unstarted === undefined ? undefined : { about: unstarted.title, render: unstarted.render };
}

const AI_CHOICE_TITLE = "Choose how AI handles your work";

function aiChoiceRow(
	{ onboarding }: GetStartedFacts,
	setupLink: ReactElement,
): GetStartedSetupRow[] {
	if (!onboarding.aiChoiceRequired) {
		return [];
	}
	const { aiChoice } = onboarding;
	return [
		aiChoice === undefined
			? {
					id: "ai-choice",
					title: AI_CHOICE_TITLE,
					status: "to-do",
					summary: "Hephaestus reviews your work and answers you only with the AI that you allow.",
					action: <InlineLink render={setupLink}>Choose your AI</InlineLink>,
					continueTo: setupLink,
				}
			: {
					id: "ai-choice",
					title: AI_CHOICE_TITLE,
					status: "done",
					summary: `You chose ${definitionFor(MEMBER_AI_CHOICE_DEFS, aiChoice).label}.`,
				},
	];
}

function accountRows(
	{ onboarding, workspaceName }: GetStartedFacts,
	setupLink: ReactElement,
): GetStartedSetupRow[] {
	return requiredLinks(onboarding.links).map((link) => {
		const id = `account:${link.connectionId}`;
		const title = `Connect your ${link.displayName} account`;
		return link.linked
			? { id, title, status: "done", summary: "Connected." }
			: {
					id,
					title,
					status: "to-do",
					summary: `${workspaceName} uses this account to know which work is yours.`,
					action: <InlineLink render={setupLink}>Connect {link.displayName}</InlineLink>,
					continueTo: setupLink,
				};
	});
}

function reviewRow(
	{ review, onboarding }: GetStartedFacts,
	requestReview: ReactElement,
): GetStartedSetupRow[] {
	if (review === undefined) {
		return [];
	}
	const status = reviewStepStatus(review.facts, onboarding);
	const title = "Your first practice review";
	if (status === "done") {
		return [
			{
				id: "first-review",
				title,
				status,
				summary: "Hephaestus has reviewed your work. The result is on your Practice profile.",
			},
		];
	}
	const { content } = review;
	if (status === undefined || content === undefined) {
		return [];
	}
	return [
		{
			id: "first-review",
			title,
			status,
			summary: (
				<>
					<span className="block font-medium text-foreground">{content.title}</span>
					{content.description}
				</>
			),
			notes: content.notes,
			// A step that waits for one above it has no way on of its own: the step above has it.
			action: status === "cannot-start" ? undefined : content.action,
			// Only a review that waits for the reader's request has a page to go to. Otherwise the reader's
			// own work starts it, or it is under way.
			continueTo:
				status === "to-do" && review.facts.blocker === "ON_REQUEST_ONLY"
					? requestReview
					: undefined,
		},
	];
}

export interface GetStartedInputs {
	workspaceName: string;
	/** The member onboarding read, which the workspace layout already holds, and its state. */
	onboarding: { state: LoadState; data: WorkspaceOnboarding | undefined };
	/** Where practices are on: the overview's state and facts, and what the first-run state says (`firstRunContent`). */
	review?: {
		state: LoadState;
		facts: GetStartedReview | undefined;
		content: FirstRunContent | undefined;
	};
	tour: TourProgress;
	links: GetStartedLinks;
}

/**
 * Get started from two reads: the member onboarding read and the overview. It never reads the
 * feedback cards, because reading them delivers them. A failed read says so in the card, with a
 * retry; the corner decides whether the pill shows at all.
 */
export function getStartedState({
	onboarding,
	review,
	links,
	...facts
}: GetStartedInputs): GetStartedState {
	const state = combinePanelStates([onboarding.state, review?.state ?? { status: "ready" }]);
	if (state.status === "error") {
		return { status: "error", onRetry: state.onRetry };
	}
	if (state.status !== "ready" || onboarding.data === undefined) {
		return { status: "loading" };
	}
	const reviewFacts = review?.facts;
	return {
		status: "ready",
		...getStartedRows(
			{
				...facts,
				onboarding: onboarding.data,
				review:
					review === undefined || reviewFacts === undefined
						? undefined
						: { facts: reviewFacts, content: review.content },
				// The same gate as the Ask Hephaestus button: a row only where Hephaestus can answer.
				conversation: conversationNotice(onboarding.data) === undefined,
			},
			links,
		),
	};
}
