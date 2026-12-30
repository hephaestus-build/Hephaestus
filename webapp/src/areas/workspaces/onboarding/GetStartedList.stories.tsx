import { expect, fn, within } from "storybook/test";
import preview from "#.storybook/preview";
import { isVisibleReference, type ProviderReference } from "@/lib/item-reference";
import { exampleReference } from "@/stories/integrations/test-data";

import type { MemberReviewReadiness, WorkSource, WorkspaceOnboarding } from "@/api/types.gen";
import { firstReviewContent } from "@/integrations/items/first-review";
import type { LoadState } from "@/lib/panel-state";
import { workspaceOnboarding } from "@/mocks/fixtures/onboarding";
import { LATEST_REVIEW, READY_REVIEW_READINESS } from "@/stories/practice-profile-story-mock-data";
import { expectNoOverflowingElement } from "@/stories/reflow";

import { reviewFromOverview } from "./get-started-open";
import { getStartedState } from "./get-started-rows";
import {
	GetStartedList,
	type GetStartedLearnRow,
	type GetStartedSetupRow,
	type GetStartedState,
} from "./GetStartedList";

const AI_CHOICE_TO_DO: GetStartedSetupRow = {
	id: "ai-choice",
	title: "Choose which AI may answer your questions",
	status: "to-do",
	summary: "Hephaestus answers your questions only with the AI that you allow.",
	action: <a href="#ai-choice">Choose your AI</a>,
};

const AI_CHOICE_DONE: GetStartedSetupRow = {
	id: "ai-choice",
	title: "Choose which AI may answer your questions",
	status: "done",
	summary: "You chose In-house.",
};

const ACCOUNT_TO_DO: GetStartedSetupRow = {
	id: "account:3",
	title: "Connect your GitLab account",
	status: "to-do",
	summary: "Acme uses this account to know which work is yours.",
	action: <a href="#connect">Connect GitLab</a>,
};

const REVIEW_TO_DO: GetStartedSetupRow = {
	id: "first-review",
	title: "Your first practice review",
	status: "to-do",
	summary: (
		<>
			<span className="block font-medium text-foreground">
				No review recorded for your work yet
			</span>
			Hephaestus reviews your work against the practices that Acme chose.
		</>
	),
	notes: <p>A review of your work can start when you open a pull request.</p>,
};

const LEARN: GetStartedLearnRow[] = [
	{
		id: "feedback-example",
		title: "Follow an example of feedback",
		summary:
			"A made-up pull request: its feedback card, the lines the review cites, and the revised work.",
		render: <a href="#example" />,
	},
	{
		id: "conversation",
		title: "Ask Hephaestus a question",
		summary: "Ask about your feedback, the practices, or your recent work.",
		render: <a href="#conversation" />,
	},
];

const PARTLY_DONE: GetStartedState = {
	status: "ready",
	setup: [AI_CHOICE_DONE, ACCOUNT_TO_DO, REVIEW_TO_DO],
	learn: LEARN,
	next: { rowId: "account:3", about: "Connect your GitLab account" },
};

const anchor = (href: string) => <a href={href} />;

/**
 * Get started as the app derives it from the reader's facts, so a role state's words are the
 * model's own. Admin links exist only for a reader who administers the workspace.
 */
function derived({
	blocker = null,
	latestStatus,
	onboarding = workspaceOnboarding(),
	isAdmin = false,
	workspaceSetupOpen,
	sources,
	workspaceSetupState = { status: "ready" },
}: {
	blocker?: MemberReviewReadiness["blocker"];
	latestStatus?: string;
	onboarding?: WorkspaceOnboarding;
	isAdmin?: boolean;
	workspaceSetupOpen?: boolean;
	sources?: WorkSource[];
	workspaceSetupState?: LoadState;
}): GetStartedState {
	const readiness = { ...READY_REVIEW_READINESS, blocker };
	const overview = {
		latestReview: latestStatus === undefined ? null : { ...LATEST_REVIEW, status: latestStatus },
		activeReview: null,
		reviewReadiness: readiness,
	};
	return getStartedState({
		workspaceName: "Acme",
		isAdmin,
		onboarding: { state: { status: "ready" }, data: onboarding },
		workspaceSetup: { state: workspaceSetupState, open: workspaceSetupOpen, sources },
		review: {
			state: { status: "ready" },
			facts: reviewFromOverview(overview),
			content: firstReviewContent({
				workspaceName: "Acme",
				readiness,
				reviewed: false,
				adminLinks: isAdmin
					? {
							setupSummary: (label) => <a href="#admin-settings">{label}</a>,
							reviewScope: (label) => <a href="#review-scope">{label}</a>,
						}
					: undefined,
			}),
		},
		links: {
			setup: anchor("#setup"),
			example: anchor("#example"),
			conversation: anchor("#conversation"),
			...(isAdmin
				? {
						adminSetup: anchor("#admin-settings"),
						adminIntegration: (reference: ProviderReference) =>
							anchor(
								`#admin-${isVisibleReference(reference) ? reference.origin.provider.toLowerCase() : "onboarding"}`,
							),
					}
				: {}),
		},
	});
}

const meta = preview.meta({
	component: GetStartedList,
	args: { state: PARTLY_DONE },
});

export const Default = meta.story({
	play: async ({ canvas }) => {
		const setup = within(canvas.getByRole("list", { name: "Set up" }));
		await expect(setup.getByText("Connect your GitLab account").closest("li")).toHaveAttribute(
			"aria-current",
			"step",
		);
		await expect(
			canvas.getAllByRole("listitem").filter((item) => item.hasAttribute("aria-current")),
		).toHaveLength(1);
		await expect(canvas.getAllByText("To do")).toHaveLength(2);
	},
});

/** The first review waits for the account and has no way on of its own. */
export const SetupToDo = meta.story({
	args: {
		state: {
			status: "ready",
			setup: [
				AI_CHOICE_TO_DO,
				ACCOUNT_TO_DO,
				{
					id: "first-review",
					title: "Your first practice review",
					status: "cannot-start",
					summary: "Acme reviews your work only after you connect your GitLab account.",
				},
			],
			learn: LEARN,
			next: { rowId: "ai-choice", about: "Choose which AI may answer your questions" },
		},
	},
	play: async ({ canvas }) => expect(canvas.getByText("Cannot start yet")).toBeVisible(),
});

/** The setup page shows the AI choice in its form, so its row is not in the list and the setup is not done. */
export const StepElsewhereOnThePage = meta.story({
	args: {
		state: {
			status: "ready",
			setup: [],
			learn: LEARN,
			next: { rowId: "ai-choice", about: "Choose which AI may answer your questions" },
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("list", { name: "Learn" })).toBeVisible();
		await expect(canvas.queryByText("Nothing to set up here.")).toBeNull();
	},
});

/** The AI choice and the linked account belong to the person, so in a second workspace they are done. */
export const SecondWorkspace = meta.story({
	args: {
		state: derived({
			onboarding: {
				...workspaceOnboarding(),
				aiChoice: "CLOUD",
				aiOptions: [
					{ choice: "CLOUD", conversationReady: true, practiceReviewsReady: true, models: [] },
				],
				links: [
					{
						connectionId: 8,
						displayName: "Slack",
						providerType: "SLACK",
						reference: exampleReference({
							provider: "SLACK",
							kind: "tool",
							id: "8",
							sourceKey: "8",
							title: "Slack",
						}),
						required: true,
						available: true,
						linked: true,
					},
				],
			},
		}),
	},
	play: async ({ canvas }) => {
		const setup = within(canvas.getByRole("list", { name: "Set up" }));
		await expect(setup.getAllByText("Done")).toHaveLength(2);
		await expect(setup.getAllByText("To do")).toHaveLength(1);
	},
});

export const Loading = meta.story({ args: { state: { status: "loading" } } });

export const ReadFailed = meta.story({
	args: { state: { pending: false, status: "error", onRetry: fn() } },
	play: async ({ args, canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Try again" }));
		if (args.state.status === "error") {
			await expect(args.state.onRetry).toHaveBeenCalledOnce();
		}
	},
});

export const RetryPending = meta.story({
	args: { state: { status: "error", onRetry: fn(), pending: true } },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("button", { name: "Retrying…" })).toHaveAttribute(
			"aria-disabled",
			"true",
		);
	},
});

/** The step stays open after a failed review, and never says that Hephaestus reviewed the work. */
export const ReviewDidNotFinish = meta.story({
	args: { state: derived({ latestStatus: "FAILED" }) },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Your latest review did not finish")).toBeVisible();
		await expect(canvas.queryByText(/has reviewed your work/u)).toBeNull();
	},
});

export const RequestOnlyAfterFailedReview = meta.story({
	args: { state: derived({ blocker: "ON_REQUEST_ONLY", latestStatus: "FAILED" }) },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Reviews here start only on request")).toBeVisible();
		await expect(canvas.queryByText(/did not finish/u)).toBeNull();
	},
});

/** No practice reviews anyone's work yet, which is the admin's to change. A member meets no such step. */
export const AdminSetupGap = meta.story({
	args: { state: derived({ blocker: "NO_PRACTICE", isAdmin: true }) },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("No practice here reviews your work yet")).toBeVisible();
	},
});

export const AdminWorkspaceSetup = meta.story({
	args: { state: derived({ isAdmin: true, workspaceSetupOpen: true }) },
	play: async ({ canvas }) => {
		const setup = within(canvas.getByRole("list", { name: "Set up" }));
		await expect(setup.getByText(/^Connect a source/u)).toBeVisible();
		await expect(setup.getByRole("link", { name: "Open the setup summary" })).toHaveAttribute(
			"href",
			"#admin-settings",
		);
	},
});

/** One read of several failed: the other rows stay, and nothing claims that every step is done. */
export const WorkspaceSetupReadFailed = meta.story({
	args: {
		state: derived({
			isAdmin: true,
			latestStatus: "COMPLETE",
			workspaceSetupState: {
				status: "error",
				error: new Error("no answer"),
				pending: false,
				onRetry: fn(),
			},
		}),
	},
	play: async ({ args, canvas, userEvent }) => {
		await expect(canvas.getByText("Your first practice review")).toBeVisible();
		await expect(canvas.queryByText("Every step is done.")).toBeNull();
		await userEvent.click(canvas.getByRole("button", { name: "Try again" }));
		if (args.state.status === "ready") {
			await expect(args.state.failure?.onRetry).toHaveBeenCalledOnce();
		}
	},
});

/** Members cannot connect their Slack account until an admin reconnects it, and see no row for it. */
export const AdminIntegrationDown = meta.story({
	args: {
		state: derived({
			isAdmin: true,
			onboarding: {
				...workspaceOnboarding(),
				links: [
					{
						connectionId: 8,
						displayName: "Slack",
						providerType: "SLACK",
						reference: exampleReference({
							provider: "SLACK",
							kind: "tool",
							id: "8",
							sourceKey: "8",
							title: "Slack",
						}),
						required: true,
						available: false,
						linked: false,
					},
				],
			},
		}),
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Reconnect Slack")).toBeVisible();
		await expect(canvas.getByRole("link", { name: "Open Slack" })).toHaveAttribute(
			"href",
			"#admin-slack",
		);
	},
});

export const FirstCollectionSync = meta.story({
	args: {
		state: derived({
			isAdmin: true,
			workspaceSetupOpen: true,
			sources: [
				{
					reference: exampleReference({
						provider: "OUTLINE",
						id: "4",
						kind: "tool",
						title: "Outline",
					}),
					active: true,
					usable: true,
					selected: true,
					ready: false,
					failed: false,
				},
			],
		}),
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Syncing work from Outline for the first time.")).toBeVisible();
	},
});

export const Narrow = meta.story({
	parameters: { layout: "padded" },
	globals: { viewport: { value: "reflow" } },
	play: async () => expectNoOverflowingElement(),
});
