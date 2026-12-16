import { expect } from "storybook/test";
import preview from "#.storybook/preview";
import type { FeedbackCopy } from "@/api/types.gen";
import { WRITTEN_BY_HEPHAESTUS } from "@/components/common/WrittenByHephaestusNote";
import { expectNoPageOverflow } from "@/stories/reflow";
import { feedbackMarkdownLoader } from "./feedback-markdown-loader";
import { PRIVATE_FEEDBACK_TEXT, reviewFeedbackDetail } from "./fixtures";
import { ReviewPackage } from "./ReviewPackage";

const longPath =
	"server/src/main/java/de/tum/cit/aet/hephaestus/integration/provider/gitlab/WorkspaceMembershipReconciliationService.java";
const copy = (fields: Partial<FeedbackCopy> & Pick<FeedbackCopy, "id" | "kind" | "position">) =>
	({
		body: null,
		conversationEntryId: null,
		endLine: null,
		externalRef: null,
		externalUrl: null,
		lastError: null,
		readback: null,
		path: null,
		postedAt: null,
		side: null,
		startLine: null,
		state: "POSTED",
		stopReason: null,
		writeStartedAt: null,
		...fields,
	}) satisfies FeedbackCopy;

const copies = [
	copy({
		id: "copy-summary",
		kind: "SUMMARY",
		position: 0,
		body: "### Keep the retry boundary explicit\n\nThe review found one error-handling change to make.",
	}),
	copy({
		id: "copy-line-note",
		kind: "LINE_NOTE",
		position: 1,
		body: "Catch only the provider failure that is safe to retry; programming errors must still surface.",
		path: longPath,
		side: "NEW",
		startLine: 148,
		endLine: 152,
		state: "FAILED",
	}),
];
const feedback = { ...reviewFeedbackDetail, destination: "ON_WORK" as const, copies };

const meta = preview.meta({
	component: ReviewPackage,
	loaders: [feedbackMarkdownLoader],
	parameters: {
		layout: "padded",
		chromatic: { viewports: [320, 1440] },
	},
	globals: { viewport: { value: "reflow" } },
	tags: ["autodocs"],
	args: { feedback, defaultExpanded: true },
	decorators: [
		(Story) => (
			<div className="mx-auto w-full max-w-4xl">
				<Story />
			</div>
		),
	],
});

export const ExactSummaryAndInlinePackage = meta.story({
	globals: { theme: "dark" },
	play: async ({ canvas }) => {
		await expect(
			canvas.getByRole("heading", { name: "Keep the retry boundary explicit" }),
		).toBeVisible();
		await expect(canvas.getByText(longPath)).toBeVisible();
		// The summary and the line notes each carry the AI label.
		await expect(canvas.getAllByText(WRITTEN_BY_HEPHAESTUS)).toHaveLength(2);
		await expect(
			canvas.getByText(
				"Catch only the provider failure that is safe to retry; programming errors must still surface.",
			),
		).toBeVisible();
		await expectNoPageOverflow();
	},
});

export const PrivatePlaceNeverShown = meta.story({
	args: {
		feedback: {
			...feedback,
			destination: "PRACTICE_PAGE",
			copies: copies.map((each) => ({ ...each, body: PRIVATE_FEEDBACK_TEXT })),
		},
	},
	parameters: { chromatic: { viewports: [1440] } },
	play: async ({ canvas }) => {
		await expect(
			canvas.getByText(/written for the developer’s own practice pages and is withheld/u),
		).toBeVisible();
		await expect(canvas.queryByText(PRIVATE_FEEDBACK_TEXT)).toBeNull();
		await expect(canvas.queryByText(WRITTEN_BY_HEPHAESTUS)).toBeNull();
		await expect(canvas.queryByText(longPath)).toBeNull();
	},
});
