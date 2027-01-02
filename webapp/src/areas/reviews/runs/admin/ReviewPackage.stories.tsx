import { expect } from "storybook/test";
import preview from "#.storybook/preview";
import type { FeedbackCopy } from "@/api/types.gen";
import { WRITTEN_BY_HEPHAESTUS } from "@/domain/learning/WrittenByHephaestusNote";
import { gitlabMergeRequest } from "@/mocks/fixtures/review-items";
import { reviewFeedbackDetail } from "@/mocks/fixtures/review-records";
import { feedbackMarkdownLoader } from "@/stories/feedback-markdown-loader";
import { expectNoPageOverflow } from "@/stories/reflow";
import { ReviewPackage } from "./ReviewPackage";

const longPath =
	"server/src/main/java/de/tum/cit/aet/hephaestus/integration/provider/gitlab/WorkspaceMembershipReconciliationService.java";
const copy = (fields: Partial<FeedbackCopy> & Pick<FeedbackCopy, "id" | "kind" | "position">) =>
	({
		body: null,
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
		// The summary and the comments at specific places each carry the AI label.
		await expect(canvas.getAllByText(WRITTEN_BY_HEPHAESTUS)).toHaveLength(2);
		await expect(
			canvas.getByText(
				"Catch only the provider failure that is safe to retry; programming errors must still surface.",
			),
		).toBeVisible();
		await expectNoPageOverflow();
	},
});

export const GitLabFileNote = meta.story({
	args: {
		feedback: { ...feedback, item: gitlabMergeRequest, location: "GITLAB" },
		defaultExpanded: false,
	},
	play: async ({ canvas, userEvent }) => {
		const note = canvas.getByRole("button", { name: /WorkspaceMembershipReconciliationService/u });
		await userEvent.click(note);
		await expect(note).toHaveAttribute("aria-expanded", "true");
		await expect(canvas.getByText(/Catch only the provider failure/u)).toBeVisible();
	},
});

/** The words of a conversation are never drawn, also when the caller supplies them. */
export const ForConversation = meta.story({
	args: { feedback: { ...feedback, destination: "CONVERSATION" } },
	parameters: { chromatic: { viewports: [1440] } },
	play: async ({ canvas }) => {
		await expect(
			canvas.getByText("Hephaestus raises this in a conversation with the developer."),
		).toBeVisible();
		await expect(canvas.queryByText(longPath)).toBeNull();
	},
});
