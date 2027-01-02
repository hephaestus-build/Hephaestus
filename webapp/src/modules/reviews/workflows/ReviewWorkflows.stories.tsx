import { expect, within } from "storybook/test";

import preview from "#.storybook/preview";
import { InlineLink } from "@/components/ui/inline-link";
import { expectNoPageOverflow } from "@/stories/reflow";

import { ReviewWorkflows } from "./ReviewWorkflows";

const meta = preview.meta({
	component: ReviewWorkflows,
	parameters: { layout: "padded" },
	args: {
		workflows: [
			{ key: "description", name: "Description of the change", state: "ANSWERED" },
			{ key: "tests", name: "Tests and failure paths", state: "ANSWERED" },
		],
	},
});

/** Each workflow gave its answer. */
export const Answered = meta.story({
	play: async ({ canvas }) => {
		await expect(canvas.getAllByRole("listitem")).toHaveLength(2);
		await expect(canvas.getAllByText("Answered")).toHaveLength(2);
	},
});

/** The review still works. Only a workflow that it left out already has a reason. */
export const Open = meta.story({
	args: {
		workflows: [
			{ key: "description", name: "Description of the change", state: "OPEN" },
			{ key: "checks", name: "CI checks", state: "WITHHELD", reason: "NO_CHECKS_REPORTED" },
		],
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Not answered yet")).toBeVisible();
		await expect(
			canvas.getByText("It needs the CI checks of this commit, and none were reported."),
		).toBeVisible();
	},
});

/**
 * A workflow can end without an answer, or with questions that stay open. The reason can come from the
 * run, from the end of the review, or from a server that knows more reasons than this page.
 */
export const WithoutAnAnswer = meta.story({
	args: {
		workflows: [
			{ key: "a", name: "Description of the change", state: "ANSWERED", reason: "UNREADABLE" },
			{ key: "b", name: "Small changes", state: "WITHHELD", reason: "PROVIDER_FAILED" },
			{ key: "c", name: "Tests", state: "WITHHELD", reason: "CANCELLED_BY_ADMIN" },
			{ key: "d", name: "Handover", state: "WITHHELD", reason: "ANOTHER_REASON" },
			{ key: "e", name: "Review comments", state: "ANSWERED", reason: "WITHHELD" },
			{ key: "f", name: "Readable boards", state: "WITHHELD", reason: "AI_NOT_ALLOWED" },
		],
	},
	play: async ({ canvas }) => {
		const rows = canvas.getAllByRole("listitem");
		const reasons = [
			/Partly answered.*A part of the work could not be read\./u,
			/No answer.*The model provider could not complete the request\./u,
			/No answer.*A workspace admin canceled it\./u,
			/No answer.*The reason is unavailable\./u,
			/Partly answered.*Hephaestus was not permitted to read a part of the work/u,
			/No answer.*The AI choice of a person whose work this is does not allow a review\./u,
		];
		for (const [index, reason] of reasons.entries()) {
			await expect(rows[index]).toHaveTextContent(reason);
		}
	},
});

/** Everybody but an admin who can open the work reads that it was skipped, without a hint at a person. */
export const WithoutTheTrueReason = meta.story({
	args: {
		workflows: [
			{ key: "a", name: "Handover", state: "WITHHELD", reason: "NOT_REVIEWED" },
			{ key: "b", name: "Review comments", state: "ANSWERED", reason: "NOT_REVIEWED" },
		],
	},
	play: async ({ canvas }) => {
		const rows = canvas.getAllByRole("listitem");
		await expect(rows[0]).toHaveTextContent(
			/No answer.*Not reviewed\. This says nothing about the work\./u,
		);
		await expect(rows[1]).toHaveTextContent(
			/Partly answered.*A part of it was not reviewed\. This says nothing about the work\./u,
		);
	},
});

/** Long names wrap on a phone, and a name can lead to the run of the workflow. */
export const OnAPhone = meta.story({
	globals: { viewport: { value: "reflow" } },
	args: {
		name: ({ name }) => <InlineLink href="/run">{name}</InlineLink>,
		workflows: [
			{
				key: "a",
				name: "Every public method that the change adds says what it returns and when it refuses",
				state: "ANSWERED",
				reason: "LIMIT",
			},
		],
	},
	play: async ({ canvas }) => {
		const row = within(canvas.getByRole("listitem"));
		await expect(row.getByRole("link", { name: /^Every public method/u })).toBeVisible();
		await expectNoPageOverflow();
	},
});
