import type { ReactElement } from "react";

import type { WorkspaceOnboarding } from "@/api/types.gen";
import { InlineLink } from "@/components/common/InlineLink";
import { combinePanelStates, type LoadState } from "@/components/common/panel-state";
import { definitionFor } from "@/components/common/status-def";
import type { FirstRunContent } from "@/components/practice-profile/ProfileFirstRun";
import { MEMBER_AI_CHOICE_DEFS } from "@/components/practice-vocabulary/data-handling-defs";
import { conversationNotice } from "@/lib/conversation-availability";
import { requiredLinks } from "@/lib/onboarding-links";

import { type GetStartedReview, reviewStepStatus } from "./get-started-open";
import type {
	GetStartedLearnRow,
	GetStartedNext,
	GetStartedSetupRow,
	GetStartedState,
} from "./GetStarted";

/** The reader's facts that Get started is built from. Each comes from the server. */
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
	/** This account followed the example to its end, by this browser's record. */
	exampleFollowed?: boolean;
}

/** The controls the rows lead to. Each is a `render` slot, so the words stay with the row. */
export interface GetStartedLinks {
	/** The page where the reader makes their AI choice and connects accounts. */
	setup: ReactElement;
	/** The page where the reader asks for a review, where reviews run only on request. */
	requestReview: ReactElement;
	/** The example of feedback; absent where the workspace reviews no practices. */
	example?: ReactElement;
	conversation: ReactElement;
}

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
	const example: GetStartedLearnRow[] =
		facts.review === undefined || links.example === undefined
			? []
			: [
					{
						id: "feedback-example",
						title: "Follow an example of feedback",
						summary:
							"A made-up pull request: its feedback card, the lines the review cites, and the revised work.",
						render: links.example,
						done: facts.exampleFollowed === true,
					},
				];
	const conversation: GetStartedLearnRow[] = facts.conversation
		? [
				{
					id: "conversation",
					title: "Ask Hephaestus a question",
					summary: "Ask about your feedback, the practices, or your recent work.",
					render: links.conversation,
				},
			]
		: [];
	return { setup, learn: [...example, ...conversation], next: nextStep(setup, example) };
}

/**
 * The one way on that Get started offers: the first setup step that the reader can take now. While
 * setup is still open and no step is theirs to take, such as while the first review waits for their
 * own work, the example of feedback. Nothing once setup is done.
 */
function nextStep(
	setup: readonly GetStartedSetupRow[],
	example: readonly GetStartedLearnRow[],
): GetStartedNext | undefined {
	for (const row of setup) {
		if (row.status !== "done" && row.continueTo !== undefined) {
			return { rowId: row.id, about: row.title, render: row.continueTo };
		}
	}
	const open = setup.some((row) => row.status !== "done");
	const first = example.find((row) => row.done !== true);
	return open && first !== undefined
		? { rowId: first.id, about: first.title, render: first.render }
		: undefined;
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

const LATEST_REVIEW_DONE: Record<"complete" | "partial" | "unknown", string> = {
	complete:
		"Hephaestus has reviewed your work. The review is beside the title of your Practice profile.",
	partial:
		"Hephaestus reviewed the part of your work that it reached. The review is beside the title of your Practice profile.",
	unknown: "Your latest review is beside the title of your Practice profile.",
};

function reviewRow(
	{ review, onboarding }: GetStartedFacts,
	requestReview: ReactElement,
): GetStartedSetupRow[] {
	if (review === undefined) {
		return [];
	}
	const status = reviewStepStatus(review.facts, onboarding);
	const title = "Your first practice review";
	const { latest, blocker } = review.facts;
	if (
		status === "done" &&
		(latest === "complete" || latest === "partial" || latest === "unknown")
	) {
		return [{ id: "first-review", title, status, summary: LATEST_REVIEW_DONE[latest] }];
	}
	const { content } = review;
	if (status === undefined || status === "done" || content === undefined) {
		return [];
	}
	// A review that did not finish is not a first review that never came: the row says so first,
	// unless a new review is already under way.
	const unfinished = latest === "unfinished" && status !== "in-progress";
	return [
		{
			id: "first-review",
			title,
			status,
			summary: (
				<>
					<span className="block font-medium text-foreground">
						{unfinished && content.stage === "waiting"
							? "Your latest review did not finish"
							: content.title}
					</span>
					{unfinished && content.stage !== "waiting" && "Your latest review did not finish. "}
					{content.description}
				</>
			),
			notes: content.notes,
			// A step that waits for one above it has no way on of its own: the step above has it.
			action: status === "cannot-start" ? undefined : content.action,
			// Only a review that waits for the reader's request has a page to go to. Otherwise the reader's
			// own work starts it, or it is under way.
			continueTo: status === "to-do" && blocker === "ON_REQUEST_ONLY" ? requestReview : undefined,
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
	links: GetStartedLinks;
	exampleFollowed?: boolean;
}

/**
 * Get started from two reads: the member onboarding read and the overview. It never reads the
 * feedback cards, because reading them delivers them. A failed read says so in the card, with a
 * retry; the app shell decides whether the button shows at all.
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
