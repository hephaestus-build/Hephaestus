import type { ReactElement } from "react";

import type { WorkspaceOnboarding } from "@/api/types.gen";
import { requiredLinks } from "@/areas/workspaces/lib/onboarding-links";
import { definitionFor } from "@/components/patterns/status/status-def";
import { MEMBER_AI_CHOICE_DEFS } from "@/components/practice-vocabulary/data-handling-defs";
import type { FirstReviewContent } from "@/components/practice-vocabulary/first-review";
import { InlineLink } from "@/components/ui/inline-link";
import { conversationNotice } from "@/lib/conversation-availability";
import { combinePanelStates, type LoadState } from "@/lib/panel-state";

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
	review?: { facts: GetStartedReview; content: FirstReviewContent | undefined };
	/** Hephaestus can answer this member here: the same gate as the Ask Hephaestus button. */
	conversation: boolean;
	/** The reader administers the workspace, by their own membership: setup gaps are then theirs. */
	isAdmin?: boolean;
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
	adminSetup?: ReactElement;
	/** Where an admin repairs a required integration, by its provider type; only for an admin. */
	adminIntegration?: (providerType: string) => ReactElement;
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
		...integrationRows(facts, links.adminIntegration),
		...reviewRow(facts, links),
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
	const [first] = example;
	return open && first !== undefined
		? { rowId: first.id, about: first.title, render: first.render }
		: undefined;
}

const AI_CHOICE_TITLE = "Choose which AI may answer your questions";

/**
 * Only the reader's own questions wait for an AI choice, so the step shows only where Hephaestus can
 * answer under some choice. A missing choice holds up no review.
 */
function aiChoiceRow(
	{ onboarding }: GetStartedFacts,
	setupLink: ReactElement,
): GetStartedSetupRow[] {
	if (!onboarding.aiOptions.some((option) => option.conversationReady)) {
		return [];
	}
	const { aiChoice } = onboarding;
	return [
		aiChoice === undefined
			? {
					id: "ai-choice",
					title: AI_CHOICE_TITLE,
					status: "to-do",
					summary: "Hephaestus answers your questions only with the AI that you allow.",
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

/**
 * A required integration that the workspace cannot offer now, for a reader who administers it.
 * Members cannot connect their account until it works again; it does not hold them up, so they
 * see no row for it.
 */
function integrationRows(
	{ onboarding, isAdmin }: GetStartedFacts,
	adminIntegration: GetStartedLinks["adminIntegration"],
): GetStartedSetupRow[] {
	if (isAdmin !== true || adminIntegration === undefined) {
		return [];
	}
	return onboarding.links
		.filter((link) => link.required && !link.available)
		.map((link) => {
			const fix = adminIntegration(link.providerType);
			// The server names an integration that the workspace no longer has, so a requirement never
			// lapses without notice.
			const removed = link.providerType === "UNKNOWN";
			return {
				id: `integration:${link.connectionId}`,
				title: removed ? "Fix a required integration" : `Reconnect ${link.displayName}`,
				status: "to-do",
				summary: removed
					? "Member onboarding asks for an integration that this workspace no longer has."
					: `Members cannot connect their ${link.displayName} account here until the connection works again.`,
				action: (
					<InlineLink render={fix}>
						{removed ? "Open member onboarding" : `Open ${link.displayName}`}
					</InlineLink>
				),
				continueTo: fix,
			};
		});
}

const LATEST_REVIEW_DONE: Record<"complete" | "partial" | "unknown", string> = {
	complete: "Hephaestus has reviewed your work. The review is at the top of your Practices page.",
	partial:
		"Hephaestus reviewed the part of your work that it reached. The review is at the top of your Practices page.",
	unknown: "Your latest review is at the top of your Practices page.",
};

function reviewRow(
	{ review, onboarding, isAdmin }: GetStartedFacts,
	links: GetStartedLinks,
): GetStartedSetupRow[] {
	if (review === undefined) {
		return [];
	}
	const status = reviewStepStatus(review.facts, onboarding, isAdmin);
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
	// A blocker or a review in progress already tells the reader what happens next.
	const unfinished = latest === "unfinished" && content.stage === "waiting";
	return [
		{
			id: "first-review",
			title,
			status,
			summary: (
				<>
					<span className="block font-medium text-foreground">
						{unfinished ? "Your latest review did not finish" : content.title}
					</span>
					{content.description}
				</>
			),
			notes: content.notes,
			// A step that waits for one above it has no way on of its own: the step above has it.
			action: status === "cannot-start" ? undefined : content.action,
			continueTo: reviewContinue(status, blocker, isAdmin === true, links),
		},
	];
}

/**
 * Where the review step leads. A review that waits for the reader's request leads to the page where
 * they ask; a setup gap that the reader administers leads to Overview. Otherwise the
 * reader's own work starts the review, or it is under way.
 */
function reviewContinue(
	status: GetStartedSetupRow["status"],
	blocker: GetStartedReview["blocker"],
	isAdmin: boolean,
	links: GetStartedLinks,
): ReactElement | undefined {
	if (status !== "to-do") {
		return undefined;
	}
	if (blocker === "ON_REQUEST_ONLY") {
		return links.requestReview;
	}
	return isAdmin && (blocker === "NO_PRACTICE" || blocker === "NO_MODEL")
		? links.adminSetup
		: undefined;
}

export interface GetStartedInputs {
	workspaceName: string;
	/** The member onboarding read, which the workspace layout already holds, and its state. */
	onboarding: { state: LoadState; data: WorkspaceOnboarding | undefined };
	/** Where practices are on: the overview's state and facts, and what the first-run state says (`firstReviewContent`). */
	review?: {
		state: LoadState;
		facts: GetStartedReview | undefined;
		content: FirstReviewContent | undefined;
	};
	links: GetStartedLinks;
	isAdmin?: boolean;
}

/**
 * Get started from the member onboarding read and the first review. A failed read offers a retry.
 */
export function getStartedState({
	onboarding,
	review,
	links,
	...facts
}: GetStartedInputs): GetStartedState {
	const state = combinePanelStates([onboarding.state, review?.state ?? { status: "ready" }]);
	if (state.status === "error") {
		return { status: "error", pending: state.pending, onRetry: state.onRetry };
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
