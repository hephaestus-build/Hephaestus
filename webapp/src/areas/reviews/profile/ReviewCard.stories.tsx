import type { ComponentProps } from "react";
import { expect, within } from "storybook/test";
import preview from "#.storybook/preview";
import { exampleReference } from "@/stories/integrations/test-data";

import { outlineDocument, slackConversation } from "@/areas/reviews/practice-trace/fixtures";
import { Timeline } from "@/components/ui/timeline";
import { articleRef } from "@/integrations/items/token-fixtures";
import { useStoryFeedbackResponses } from "@/stories/feedback-ratings";
import { ownFeedbackRows } from "@/stories/feedback-rows";
import {
	detailFeedback,
	detailResult,
	listedResult,
	detailReview,
	ownFeedback,
	reviewRef,
} from "@/stories/practice-detail-story-mock-data";
import { document as storyDocument, pullRequest } from "@/stories/practice-profile-story-mock-data";
import { openProfileReview, tracedMergeRequest } from "@/stories/profile-reviews-story-mock-data";
import { expectNoPageOverflow } from "@/stories/reflow";
import { reviewExample, question } from "@/stories/review-examples";
import { daysBefore } from "@/stories/story-clock";

import { ReviewCard } from "./ReviewCard";

function Answerable(props: ComponentProps<typeof ReviewCard>) {
	const responses = useStoryFeedbackResponses();
	return <ReviewCard {...props} renderFeedback={ownFeedbackRows(responses)} />;
}

const pullRequest902 = pullRequest(902);
const decision = {
	practiceSlug: "records-decisions",
	practiceName: "Record significant decisions",
	summary: "The workspace trade-off is documented",
};
const documentation = {
	practiceSlug: "keeps-docs-current",
	practiceName: "Keep linked documentation current",
	summary: "A linked page still uses the old component name",
	problem:
		"The setup guide still refers to PracticeLoader after the rename to PracticeCatalogLoader.",
};
const review = reviewExample(detailReview.review, [decision, documentation], [detailFeedback]);

const meta = preview.meta({
	component: ReviewCard,
	parameters: { layout: "padded" },
	args: { review, renderFeedback: ownFeedbackRows() },
	render: (args) => <Answerable {...args} />,
	decorators: [
		(Story) => (
			<Timeline aria-label="Reviews">
				<Story />
			</Timeline>
		),
	],
});

export const Default = meta.story({
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("link", { name: /#902/u })).toHaveAttribute(
			"href",
			pullRequest902.reference.url,
		);
		const rows = canvas.getAllByRole("button", { expanded: true });
		await expect(rows[0]).toHaveTextContent("A linked page still uses the old component name");
		await expect(canvas.getByText("The workspace trade-off is documented")).toBeVisible();
		await expect(rows).toHaveLength(1);
		const feedback = canvas.getByRole("list", { name: "Your feedback" });
		await expect(within(feedback).getAllByRole("link")).toHaveLength(2);
		await expect(
			within(feedback).getByRole("group", { name: "Your response to the feedback on the work" }),
		).toBeVisible();
	},
});

export const ReadOnly = meta.story({
	render: (args) => <ReviewCard {...args} />,
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("list", { name: "Your feedback" })).toBeVisible();
		await expect(canvas.queryByRole("group")).toBeNull();
	},
});

/** A caller that draws no feedback rows: the card lists no feedback. */
export const WithoutFeedbackRows = meta.story({
	args: { renderFeedback: undefined },
	render: (args) => <ReviewCard {...args} />,
	play: async ({ canvas }) => {
		await expect(canvas.getByText("The workspace trade-off is documented")).toBeVisible();
		await expect(canvas.queryByRole("list", { name: "Your feedback" })).toBeNull();
	},
});

export const WithoutFeedback = meta.story({
	args: { review: { ...review, feedback: [] } },
	play: async ({ canvas }) => {
		await expect(canvas.queryByRole("list", { name: "Your feedback" })).toBeNull();
	},
});

export const SlackConversation = meta.story({
	args: {
		review: reviewExample(
			reviewRef("00000000-0000-0000-0000-000000000201", slackConversation, daysBefore(2)),
			[
				{
					practiceSlug: "state-the-goal",
					practiceName: "State the goal",
					summary: "The thread asks how to roll back the pricing migration",
				},
				question,
			],
			[ownFeedback("00000000-0000-0000-0000-000000000211", { destination: "PRACTICE_PAGE" })],
		),
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText(question.problem)).toBeVisible();
		await expect(canvas.getByRole("link")).toHaveAttribute("href", slackConversation.reference.url);
		await expect(canvas.getByText("On the practice page")).toBeVisible();
	},
});

const restoreSteps = [
	{
		practiceSlug: "name-the-backup",
		practiceName: "Identify the backup",
		summary: "The runbook names the snapshot to restore",
	},
	{
		practiceSlug: "verify-recovery",
		practiceName: "Check the restored workspace",
		summary: "The runbook ends before the recovery check",
		problem:
			"The last step starts the service but does not check whether members can open the workspace.",
	},
];

export const OutlineDocument = meta.story({
	args: {
		review: reviewExample(
			reviewRef("00000000-0000-0000-0000-000000000202", outlineDocument, daysBefore(2)),
			restoreSteps,
			[ownFeedback("00000000-0000-0000-0000-000000000212", { destination: "PRACTICE_PAGE" })],
		),
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("link")).toHaveAttribute("href", outlineDocument.reference.url);
		await expect(canvas.getByRole("list", { name: "Problems" })).toHaveTextContent(
			"members can open the workspace",
		);
	},
});

export const GitLabMergeRequest = meta.story({
	args: {
		review: reviewExample(
			openProfileReview.review,
			[
				{
					practiceSlug: "explain-changes",
					practiceName: "Explain each change",
					summary: "The merge request explains why the API needs a timeout",
				},
				{
					practiceSlug: "cover-timeouts",
					practiceName: "Test timeout handling",
					summary: "The tests cover only successful replies",
					problem: "No test checks what the API returns when the upstream service times out.",
				},
			],
			openProfileReview.feedback,
		),
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("link", { name: /!1423/u })).toHaveAttribute(
			"href",
			tracedMergeRequest.reference.url,
		);
		await expect(canvas.getByRole("link", { name: /Read the feedback comment/u })).toHaveAttribute(
			"href",
			`${tracedMergeRequest.reference.url ?? ""}#note_2481902`,
		);
	},
});

export const Quillroom = meta.story({
	args: {
		review: reviewExample(
			reviewRef(
				"00000000-0000-0000-0000-000000000208",
				{ id: "4375", kind: articleRef.kind, reference: articleRef },
				daysBefore(2),
			),
			[
				{
					practiceSlug: "record-consent",
					practiceName: "Record permission to publish",
					summary: "The article lists the names approved for the map",
				},
			],
		),
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("link")).toHaveAttribute("href", articleRef.url);
		await expect(canvas.getByText(articleRef.origin.name)).toBeVisible();
	},
});

export const WithoutALink = meta.story({
	args: {
		review: reviewExample(
			reviewRef(
				"00000000-0000-0000-0000-000000000204",
				{
					...pullRequest902,
					reference: { ...pullRequest902.reference, url: undefined, place: undefined },
				},
				daysBefore(2),
			),
			[decision, documentation],
			[ownFeedback(detailFeedback.id)],
		),
	},
	play: async ({ canvas }) => {
		await expect(canvas.queryByRole("link")).toBeNull();
	},
});

const soleReview = {
	...detailReview,
	results: [{ ...listedResult(detailResult), practiceName: "Keep changes focused" }],
};

export const OneResult = meta.story({
	args: { review: soleReview },
	play: async ({ canvas }) => {
		const [, resultRow] = canvas.getAllByRole("listitem");
		if (!resultRow) {
			throw new Error("Expected the card's one result row.");
		}
		const rows = resultRow.closest("ul");
		await expect(rows?.parentElement?.firstElementChild).toBe(rows);

		const summary = canvas.getByText("The refactor and the fix arrived together");
		const item = canvas.getByRole("link", { name: /#902/u });
		await expect(resultRow).toContainElement(summary);
		await expect(resultRow).toContainElement(item);
		await expect(canvas.getByText("HephaestusTest/practice-validation")).toBeVisible();
		await expect(summary.compareDocumentPosition(item)).toBe(Node.DOCUMENT_POSITION_FOLLOWING);
	},
});

const denseReview = reviewExample(
	reviewRef("00000000-0000-0000-0000-000000000205", pullRequest902, daysBefore(2)),
	[
		decision,
		{
			practiceSlug: "small-changes",
			practiceName: "Keep changes focused",
			summary: "The change does one thing",
		},
		{
			practiceSlug: "describe-what-and-why",
			practiceName: "Describe what changed and why",
			summary: "The description states the goal",
		},
		{
			practiceSlug: "covers-new-behavior",
			practiceName: "Cover new behavior with a test",
			summary: "The new branch has no test exercising it",
			problem: "Every test starts with an empty cache, so none checks a cache hit.",
		},
	],
	[detailFeedback],
);

export const ManyResults = meta.story({
	args: { review: denseReview, openOnArrival: () => false },
	play: async ({ canvas, userEvent }) => {
		await expect(
			canvas.getByRole("button", { name: /The new branch has no test exercising it/u }),
		).toBeVisible();

		const held = "The description states the goal";
		await expect(canvas.queryByText(held)).toBeNull();
		await userEvent.click(canvas.getByRole("button", { name: "Show 1 more observation" }));
		await expect(canvas.getByText(held)).toBeVisible();
		for (const result of denseReview.results) {
			await expect(canvas.getByText(result.summary ?? result.practiceName)).toBeVisible();
		}

		await userEvent.click(canvas.getByRole("button", { name: "Show less" }));
		await expect(canvas.queryByText(held)).toBeNull();
		await expect(canvas.getByText("The new branch has no test exercising it")).toBeVisible();
	},
});

const runbook = storyDocument(
	17,
	"Restore a workspace from the last backup after a failed migration and check member access",
);
export const MobileReflow = meta.story({
	args: {
		review: reviewExample(
			reviewRef(
				"00000000-0000-0000-0000-000000000207",
				{
					...runbook,
					reference: {
						...runbook.reference,
						url: undefined,
						place: exampleReference({
							id: "runbooks",
							kind: "docs.collection",
							provider: "OUTLINE",
							title: "Workspace recovery procedures",
						}),
					},
				},
				daysBefore(2),
			),
			restoreSteps,
			[ownFeedback("00000000-0000-0000-0000-000000000217", { destination: "PRACTICE_PAGE" })],
		),
	},
	parameters: {
		chromatic: { viewports: [320] },
	},
	globals: { viewport: { value: "reflow" } },
	play: expectNoPageOverflow,
});
