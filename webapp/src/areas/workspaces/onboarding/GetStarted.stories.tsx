import { expect, fn, screen, waitFor, within } from "storybook/test";
import preview from "#.storybook/preview";

import type { MemberReviewReadiness, WorkSource, WorkspaceOnboarding } from "@/api/types.gen";
import { firstReviewContent } from "@/components/practice-vocabulary/first-review";
import type { LoadState } from "@/lib/panel-state";
import { workspaceOnboarding } from "@/mocks/fixtures/onboarding";
import { expectSettledVisible } from "@/stories/overlay";
import { LATEST_REVIEW, READY_REVIEW_READINESS } from "@/stories/practice-profile-story-mock-data";
import { expectNoOverflowingElement, expectWithinViewport } from "@/stories/reflow";

import { reviewFromOverview } from "./get-started-open";
import { getStartedState } from "./get-started-rows";
import {
	GetStarted,
	GetStartedEntry,
	type GetStartedLearnRow,
	type GetStartedSetupRow,
	type GetStartedState,
} from "./GetStarted";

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
	next: { rowId: "account:3", about: "Connect your GitLab account", render: <a href="#connect" /> },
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
			content: firstReviewContent(
				{
					workspaceName: "Acme",
					readiness,
					reviewed: false,
					adminLinks: isAdmin
						? {
								setupSummary: (label) => <a href="#admin-settings">{label}</a>,
								reviewScope: (label) => <a href="#review-scope">{label}</a>,
							}
						: undefined,
				},
				"GITHUB",
			),
		},
		links: {
			setup: anchor("#setup"),
			requestReview: anchor("#activity"),
			example: anchor("#example"),
			conversation: anchor("#conversation"),
			...(isAdmin
				? {
						adminSetup: anchor("#admin-settings"),
						adminIntegration: (providerType: string) =>
							anchor(`#admin-${providerType.toLowerCase()}`),
					}
				: {}),
		},
	});
}

/** The popover, once the reader opened it. */
const card = async () => {
	const dialog = await screen.findByRole("dialog", { name: "Get started" });
	await expectSettledVisible(dialog);
	return within(dialog);
};

/**
 * A new member's steps to their first practice review, behind a button that the app shell places in
 * the sidebar of a wide window. A standard non-modal popover shows the compact list; the full list is
 * the Get started page.
 */
const meta = preview.meta({
	component: GetStarted,
	parameters: { layout: "centered", chromatic: { viewports: [1440] } },
	args: {
		state: PARTLY_DONE,
		pageLink: <a href="#get-started" />,
		onHide: fn(),
	},
});

/**
 * Keyboard only: Enter on the button opens the list, Continue names the next step and leads there,
 * and Escape gives focus back to the button.
 */
export const Default = meta.story({
	play: async ({ canvas, userEvent }) => {
		const button = canvas.getByRole("button", { name: "Get started 1 of 3 done" });
		button.focus();
		await userEvent.keyboard("{Enter}");
		const opened = await card();
		await expect(opened.getByText("1 of 3 done")).toBeVisible();
		// The row that Continue leads from is the current step, and the only one.
		const setup = within(opened.getByRole("list", { name: "Set up" }));
		await expect(setup.getByText("Connect your GitLab account").closest("li")).toHaveAttribute(
			"aria-current",
			"step",
		);
		await expect(
			opened.getAllByRole("listitem").filter((item) => item.hasAttribute("aria-current")),
		).toHaveLength(1);
		await expect(opened.getAllByText("To do")).toHaveLength(2);
		await expect(
			opened.getByRole("link", { name: "Continue: Connect your GitLab account" }),
		).toHaveAttribute("href", "#connect");
		await expect(opened.getByRole("link", { name: "All of Get started" })).toHaveAttribute(
			"href",
			"#get-started",
		);
		await userEvent.keyboard("{Escape}");
		await waitFor(async () => expect(button).toHaveFocus());
	},
});

/** A choice and an account still to do; the review waits for them and has no way on of its own. */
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
					summary: "Acme reviews your work only after you choose which AI may handle it.",
				},
			],
			learn: LEARN,
			next: {
				rowId: "ai-choice",
				about: "Choose which AI may answer your questions",
				render: <a href="#ai-choice" />,
			},
		},
	},
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Get started 0 of 3 done" }));
		const opened = await card();
		await expect(opened.getByText("Cannot start yet")).toBeVisible();
		await expect(
			opened.getByRole("link", { name: "Continue: Choose which AI may answer your questions" }),
		).toHaveAttribute("href", "#ai-choice");
	},
});

/**
 * A member's second workspace: the AI choice and the linked account belong to their account, so those
 * steps are done. Only the first review in this workspace is open.
 */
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
						required: true,
						available: true,
						linked: true,
					},
				],
			},
		}),
	},
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Get started 2 of 3 done" }));
		const opened = await card();
		const setup = within(opened.getByRole("list", { name: "Set up" }));
		await expect(setup.getAllByText("Done")).toHaveLength(2);
		await expect(setup.getByText("Your first practice review")).toBeVisible();
		await expect(setup.getAllByText("To do")).toHaveLength(1);
	},
});

/** Hide takes the offer off the reader's pages; the Get started page shows it again. */
export const Hide = meta.story({
	play: async ({ args, canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: /^Get started/u }));
		const opened = await card();
		await userEvent.click(opened.getByRole("button", { name: "Hide" }));
		await expect(args.onHide).toHaveBeenCalledOnce();
		await waitFor(async () => expect(screen.queryByRole("dialog")).toBeNull());
	},
});

/** While the facts load, the button has no count and the list holds its shape. */
export const Loading = meta.story({
	args: { state: { status: "loading" } },
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Get started" }));
		const opened = await card();
		await expect(opened.queryByText("Set up")).toBeNull();
	},
});

/** A read that failed says so in the list and offers a retry; the page itself is not affected. */
export const ReadFailed = meta.story({
	args: { state: { pending: false, status: "error", onRetry: fn() } },
	play: async ({ args, canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Get started" }));
		const opened = await card();
		await userEvent.click(opened.getByRole("button", { name: "Try again" }));
		if (args.state.status === "error") {
			await expect(args.state.onRetry).toHaveBeenCalledOnce();
		}
	},
});

export const RetryPending = meta.story({
	args: { state: { status: "error", onRetry: fn(), pending: true } },
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Get started" }));
		const opened = await card();
		await expect(opened.getByRole("button", { name: "Retrying…" })).toHaveAttribute(
			"aria-disabled",
			"true",
		);
	},
});

/**
 * Invitation, failure: the member's latest review failed. The step stays open and says that the
 * review did not finish; it never says that Hephaestus reviewed their work.
 */
export const ReviewDidNotFinish = meta.story({
	args: { state: derived({ latestStatus: "FAILED" }) },
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: /^Get started 0 of 1 done/u }));
		const opened = await card();
		const review = opened.getByText("Your first practice review").closest("li");
		if (!(review instanceof HTMLElement)) {
			throw new Error("The review step is not a list item.");
		}
		await expect(within(review).getByText("Your latest review did not finish")).toBeVisible();
		await expect(within(review).getByText("To do")).toBeVisible();
		await expect(opened.queryByText(/has reviewed your work/u)).toBeNull();
	},
});

export const RequestOnlyAfterFailedReview = meta.story({
	args: { state: derived({ blocker: "ON_REQUEST_ONLY", latestStatus: "FAILED" }) },
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: /^Get started 0 of 1 done/u }));
		const opened = await card();
		await expect(opened.getByText("Reviews here start only on request")).toBeVisible();
		await expect(opened.queryByText(/did not finish/u)).toBeNull();
		await expect(
			opened.getByRole("link", { name: "Continue: Your first practice review" }),
		).toHaveAttribute("href", "#activity");
	},
});

/**
 * New workspace: an admin whose workspace has no practice that reviews anyone's work yet. The gap
 * is theirs to close, so the step is To do and Continue leads to the setup summary. A member of the
 * same workspace meets no such step.
 */
export const AdminSetupGap = meta.story({
	args: { state: derived({ blocker: "NO_PRACTICE", isAdmin: true }) },
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: /^Get started 0 of 1 done/u }));
		const opened = await card();
		await expect(opened.getByText("No practice here reviews your work yet")).toBeVisible();
		await expect(
			opened.getByRole("link", { name: "Continue: Your first practice review" }),
		).toHaveAttribute("href", "#admin-settings");
	},
});

/**
 * New workspace: an admin whose workspace has no source of work yet, by the server's
 * own fact. The step comes first, so Continue leads to the setup summary.
 */
export const AdminWorkspaceSetup = meta.story({
	args: {
		state: derived({
			isAdmin: true,
			workspaceSetupOpen: true,
		}),
	},
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: /^Get started 0 of 2 done/u }));
		const opened = await card();
		const setup = within(opened.getByRole("list", { name: "Set up" }));
		await expect(setup.getByText(/^Connect a source/u)).toBeVisible();
		await expect(
			opened.getByRole("link", { name: "Continue: Set up the workspace" }),
		).toHaveAttribute("href", "#admin-settings");
	},
});

/**
 * The read of the workspace's setup failed for an admin whose other steps are done. The rows stay,
 * the button counts nothing, and the list offers a retry in place of "Every step is done."
 */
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
		await userEvent.click(canvas.getByRole("button", { name: "Get started" }));
		const opened = await card();
		await expect(opened.getByText("Your first practice review")).toBeVisible();
		await expect(opened.queryByText("Every step is done.")).toBeNull();
		await userEvent.click(opened.getByRole("button", { name: "Try again" }));
		if (args.state.status === "ready") {
			await expect(args.state.failure?.onRetry).toHaveBeenCalledOnce();
		}
	},
});

/**
 * Integration: Slack, which member onboarding requires, does not work. An admin gets the step to
 * reconnect it; members cannot connect their account until then, and see no row for it.
 */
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
						required: true,
						available: false,
						linked: false,
					},
				],
			},
		}),
	},
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: /^Get started 0 of 2 done/u }));
		const opened = await card();
		const setup = within(opened.getByRole("list", { name: "Set up" }));
		await expect(setup.getByText("Reconnect Slack")).toBeVisible();
		await expect(opened.getByRole("link", { name: "Open Slack" })).toHaveAttribute(
			"href",
			"#admin-slack",
		);
		await expect(opened.getByRole("link", { name: "Continue: Reconnect Slack" })).toHaveAttribute(
			"href",
			"#admin-slack",
		);
	},
});

/**
 * A long list: UI SDK sizes the popover to the room beside the button, and the list scrolls inside
 * it. A narrow window never shows the button; it has the line in the page instead (`NarrowEntry`).
 */
export const LongList = meta.story({
	args: {
		state: {
			...PARTLY_DONE,
			setup: [AI_CHOICE_TO_DO, ACCOUNT_TO_DO, { ...ACCOUNT_TO_DO, id: "account:4" }, REVIEW_TO_DO],
		},
	},
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: /^Get started/u }));
		await card();
		await expectWithinViewport(screen.getByRole("dialog", { name: "Get started" }));
	},
});

/** Dark mode: the status badges keep their contrast. */
export const Dark = meta.story({
	globals: { theme: "dark" },
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: /^Get started/u }));
		const opened = await card();
		await expect(opened.getByText("Done")).toBeVisible();
	},
});

/**
 * On a narrow window Get started is one line in the page's flow: a link to the Get started page and
 * a way to hide it. Nothing floats over the page.
 */
export const NarrowEntry = meta.story({
	parameters: { layout: "padded" },
	globals: { viewport: { value: "reflow" } },
	render: (args) => <GetStartedEntry {...args} />,
	play: async ({ args, canvas, userEvent }) => {
		const link = canvas.getByRole("link", { name: /^Get started 1 of 3 done/u });
		await expect(link).toHaveAttribute("href", "#get-started");
		await expectNoOverflowingElement();
		await userEvent.click(canvas.getByRole("button", { name: "Hide Get started" }));
		await expect(args.onHide).toHaveBeenCalledOnce();
	},
});

export const FirstCollectionSync = meta.story({
	args: {
		state: derived({
			isAdmin: true,
			workspaceSetupOpen: true,
			sources: [
				{
					provider: "OUTLINE",
					active: true,
					usable: true,
					selected: true,
					ready: false,
					failed: false,
				},
			],
		}),
	},
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: /^Get started 0 of 2 done/u }));
		const opened = await card();
		await expect(opened.getByText("Syncing work from Outline for the first time.")).toBeVisible();
	},
});
