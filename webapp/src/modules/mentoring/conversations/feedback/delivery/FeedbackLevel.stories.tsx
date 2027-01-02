import { expect, fn, screen, within } from "storybook/test";
import preview, { isolatedDocs } from "#.storybook/preview";

import type { ReviewFeedbackDetail } from "@/api/types.gen";
import { ModelLinkHostsContext } from "@/components/patterns/content/model-links";
import { withPageBehind } from "@/stories/decorators";
import { InLevelStack } from "@/stories/level-stack";
import { settledDrawerPanel } from "@/stories/overlay";
import { expectNoPanelOverflow } from "@/stories/reflow";
import {
	expectSectionHeadings,
	expectSectionLines,
	expectSectionsFold,
} from "@/stories/section-lines";
import { hoursBefore } from "@/stories/story-clock";
import { levelsOpenedBy } from "@/test/detail-stack";
import { precedes } from "@/test/dom";

import { feedbackMarkdownLoader } from "@/app/feedback-markdown-example";
import {
	deliveredFeedbackDetail,
	longFeedbackDetail,
	POSTED_SUMMARY_COMMENT_WITH_FOOTER_MARKER,
	reviewFeedbackDetail,
	withdrawnFeedbackDetail,
} from "@/mocks/fixtures/review-records";
import { feedbackLevel } from "@/modules/reviews/history/shared/record-levels";
import { developerLabel } from "@/modules/reviews/history/shared/ReviewPerson";
import { forgetFolds } from "@/stories/section-folds";
import { FeedbackLevel } from "./FeedbackLevel";

const ready = (feedback: ReviewFeedbackDetail) => ({ status: "ready" as const, feedback });

const meta = preview.meta({
	component: FeedbackLevel,
	loaders: [feedbackMarkdownLoader],
	parameters: { docs: isolatedDocs, layout: "fullscreen" },
	// A workspace page lists the hosts that model-written links may reach; here, the fixtures' hosts.
	decorators: [
		withPageBehind,
		(Story) => (
			<ModelLinkHostsContext value={["example.com", "hephaestus.example"]}>
				<Story />
			</ModelLinkHostsContext>
		),
	],
	tags: ["drawer-level"],
	args: {
		path: { behind: [{ label: "Reviews", depth: 0 }], onClose: fn() },
		feedback: ready(reviewFeedbackDetail),
	},
	argTypes: { path: { control: false } },
	render: (args) => (
		<InLevelStack entry={feedbackLevel(reviewFeedbackDetail.id)} path={args.path}>
			{(level) => <FeedbackLevel {...args} {...level} />}
		</InLevelStack>
	),
	// A fold is kept in this browser, so every story starts with all sections open.
	beforeEach: () => {
		forgetFolds("feedback-level:");
		return () => forgetFolds("feedback-level:");
	},
});

/** A chip in the header: what became of the feedback, under the title, where standing goes. */
async function expectHeaderChip(panel: HTMLElement, label: string) {
	const [chip] = within(panel).getAllByText(label);
	if (!chip) {
		throw new Error(`No "${label}" on the level`);
	}
	await expect(precedes(within(panel).getByRole("heading", { level: 2 }), chip)).toBe(true);
}

function history(panel: HTMLElement) {
	return within(within(panel).getByRole("list", { name: "History" }));
}

/** The level's default: delivered feedback, with its sections parted, at one size, and foldable. */
export const Delivered = meta.story({
	args: { feedback: ready(deliveredFeedbackDetail) },
	play: async ({ userEvent }) => {
		const panelElement = await settledDrawerPanel();
		const panel = within(panelElement);
		// What it is, State and history, What it says, Based on, Technical.
		await expectSectionLines(panelElement, 4);
		await expectSectionHeadings(panelElement);
		await expectSectionsFold(panelElement, userEvent);
		await expectHeaderChip(panelElement, "Delivered");
		await expect(panel.getByRole("heading", { level: 2 })).toHaveTextContent(
			`For ${developerLabel(deliveredFeedbackDetail.person)}`,
		);
		await expect(panel.getByRole("link", { name: /^Open the comment/u })).toHaveAttribute(
			"href",
			expect.stringContaining("#issuecomment-"),
		);
		history(panelElement).getByText("Delivered");
		await expect(panel.queryByRole("region", { name: "Answer" })).toBeNull();
	},
});

/**
 * A summary comment on the pull request: "What it says" shows the posted text as the developer saw
 * it on GitHub, without the hidden marker and the hidden line where its footer starts, and with the
 * footer as small print.
 */
export const DeliveredSummaryCommentWithFooterMarker = meta.story({
	args: {
		feedback: ready({
			...deliveredFeedbackDetail,
			body: POSTED_SUMMARY_COMMENT_WITH_FOOTER_MARKER,
		}),
	},
	play: async () => {
		const panel = within(await settledDrawerPanel());
		const rendered = panel.getByRole("tabpanel", { name: "Rendered" });
		await expect(rendered.textContent).toContain("The description needs its purpose and coverage.");
		await expect(rendered.textContent).not.toMatch(/<!--|<sub>|hephaestus-disclosure/u);
		await expect(
			within(rendered).getByRole("link", {
				name: "Why you see this and how to stop it (opens in a new tab)",
			}),
		).toBeVisible();
	},
});

/** The developer answered: their answer, their rating and their note, in their words. */
export const Answered = meta.story({
	args: {
		feedback: ready({
			...deliveredFeedbackDetail,
			response: {
				resolution: "DISAGREE",
				usefulness: "UNHELPFUL",
				comment: "The rename was its own pull request.",
				createdAt: hoursBefore(1),
			},
		}),
	},
	play: async () => {
		const panel = within(await settledDrawerPanel());
		const answer = within(panel.getByRole("region", { name: "Answer" }));
		await expect(answer.getByText("Disagree")).toBeVisible();
		await expect(answer.getByText("Not helpful")).toBeVisible();
		await expect(answer.getByText("The rename was its own pull request.")).toBeVisible();
	},
});

/** Hephaestus took the comment back, so the sheet has no text and no link to it. */
export const Withdrawn = meta.story({
	args: { feedback: ready(withdrawnFeedbackDetail) },
	play: async () => {
		const panelElement = await settledDrawerPanel();
		const panel = within(panelElement);
		await expectHeaderChip(panelElement, "Withdrawn");
		const events = history(panelElement);
		events.getByText("Delivered");
		events.getByText("Withdrawn");
		await expect(panel.queryByRole("region", { name: "What it says" })).toBeNull();
		await expect(panel.queryByRole("link", { name: /^Open the comment/u })).toBeNull();
	},
});

/** Long feedback reads whole at 320 px, Rendered or as its Source. */
export const Reflow = meta.story({
	args: { feedback: ready(longFeedbackDetail) },
	parameters: { chromatic: { viewports: [320] } },
	globals: { viewport: { value: "reflow" } },
	play: async ({ userEvent }) => {
		const panelElement = await settledDrawerPanel();
		await expectNoPanelOverflow(panelElement);
		const panel = within(panelElement);
		const rendered = panel.getByRole("tabpanel", { name: "Rendered" });
		await expect(within(rendered).getByText(/2 issues to tighten in this change/u)).toBeVisible();
		await userEvent.click(panel.getByRole("tab", { name: "Source" }));
		await expect(panel.getByRole("tabpanel", { name: "Source" }).textContent).toContain("```java");
		// Back to where the reader starts, which the accessibility check then reads at this width.
		await userEvent.click(panel.getByRole("tab", { name: "Rendered" }));
		await expect(panel.getByRole("tabpanel", { name: "Rendered" })).toBeVisible();
	},
});

/**
 * The drawer is named by its title, so the heading stands while the record loads; the path stays
 * usable.
 */
export const Loading = meta.story({
	args: { feedback: { status: "loading" } },
	play: async () => {
		const panel = within(await settledDrawerPanel());
		await expect(panel.getByRole("heading", { level: 2 })).toHaveAccessibleName(
			"Loading Feedback…",
		);
		panel.getByRole("button", { name: "Reviews" });
		await expect(panel.queryByText("We could not load this feedback")).not.toBeInTheDocument();
	},
});

export const LoadFailed = meta.story({
	args: {
		feedback: {
			status: "error",
			pending: false,
			error: { status: 500 },
			onRetry: fn(),
		},
	},
	play: async () => {
		const panel = within(await settledDrawerPanel());
		await expect(panel.getByText("We could not load this feedback")).toBeVisible();
		// With no record to name it, the level is named for what it is.
		await expect(screen.getByRole("dialog")).toHaveAccessibleName("Feedback");
		await expect(panel.getByRole("button", { name: "Retry" })).toBeEnabled();
	},
});

/** The tool did not give the text, or the admin may not read the work. */
export const TextNotRead = meta.story({
	args: { feedback: ready({ ...deliveredFeedbackDetail, textHidden: true, body: null }) },
	play: async () => {
		const panel = within(await settledDrawerPanel());
		await expect(
			panel.getByText("Hephaestus could not read the text of this comment for you."),
		).toBeVisible();
	},
});

/** The question did not apply or stayed open, and nobody can read the work now. */
export const BasedOnHiddenWork = meta.story({
	args: {
		feedback: ready({
			...reviewFeedbackDetail,
			finding: {
				...reviewFeedbackDetail.finding,
				statement: null,
				checks: reviewFeedbackDetail.finding.checks.map((check) => ({ ...check, answer: null })),
			},
		}),
	},
	play: async () => {
		const basis = within(
			within(await settledDrawerPanel()).getByRole("region", { name: "Based on" }),
		);
		await expect(
			basis.getByText("What the review found is hidden because you can’t open this work now."),
		).toBeVisible();
		await expect(basis.getAllByText("No answer")).toHaveLength(
			reviewFeedbackDetail.finding.checks.length,
		);
	},
});

/** Two practices and two questions, each with its answer. The review opens in this sheet's place. */
export const BasedOnSeveralAnswers = meta.story({
	args: {
		feedback: ready({
			...reviewFeedbackDetail,
			finding: {
				id: "cccccccc-0000-4000-8000-000000000001",
				statement: "The error message names no failed operation.",
				practices: [
					{ slug: "error-state-visible", name: "Show the error state" },
					{ slug: "the-change-explains-itself", name: "The change explains itself" },
				],
				checks: [
					{
						id: "cccccccc-0000-4000-8000-000000000002",
						question: "Does each error message name the operation that failed?",
						answer: "No",
					},
					{
						id: "cccccccc-0000-4000-8000-000000000003",
						question: "Does the description say why the change is needed?",
						answer: "In part",
					},
				],
			},
		}),
	},
	play: async () => {
		const panelElement = await settledDrawerPanel();
		const basis = within(within(panelElement).getByRole("region", { name: "Based on" }));
		await expect(basis.getByText("The error message names no failed operation.")).toBeVisible();
		await expect(basis.getByText("Show the error state, The change explains itself")).toBeVisible();
		await expect(basis.getAllByRole("definition").map((answer) => answer.textContent)).toEqual([
			"No",
			"In part",
		]);
		await expect(levelsOpenedBy(basis.getByRole("link", { name: "Open the review" }))).toEqual([
			`review:${reviewFeedbackDetail.reviewId}`,
		]);
		await expectNoPanelOverflow(panelElement);
	},
});
