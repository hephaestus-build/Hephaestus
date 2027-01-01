import { expect, fn, within } from "storybook/test";
import preview from "#.storybook/preview";

import { expectNoPageOverflow } from "@/stories/reflow";

import { EntryCheckedBy } from "./EntryCheckedBy";
import { entryByKey, entryCriteria } from "./learning-fixtures";

/** An ACTIVE practice that a question, a Check and a Finding name. */
const reviewable = entryByKey("keep-the-change-reviewable");

const meta = preview.meta({
	component: EntryCheckedBy,
	parameters: { layout: "padded" },
	args: {
		entry: reviewable,
		state: { status: "ready", criteria: entryCriteria },
		workflowLink: ({ key }) => <a href={`?page=workflow&key=${key}`} />,
	},
});

/**
 * Three questions of two Workflows. A question that names the practice in both ways shows once. The
 * last line says why the menu has no Delete.
 */
export const Default = meta.story({
	play: async ({ canvas }) => {
		const rows = canvas.getAllByRole("listitem");
		await expect(rows).toHaveLength(3);
		await expect(rows[0]).toHaveTextContent(
			"Can a reviewer read the whole change in one sitting?Change review · Based on this practice and relevant to it",
		);
		await expect(rows[1]).toHaveTextContent("Change review · Based on this practice");
		await expect(rows[2]).toHaveTextContent("Change description · Relevant to this practice");
		await expect(
			within(canvas.getByRole("list")).getByRole("link", { name: "Change description" }),
		).toHaveAttribute("href", "?page=workflow&key=change-description");
		await expect(
			canvas.getByText("Based on: this practice is the reason for the question."),
		).toBeVisible();
		await expect(
			canvas.getByText("Relevant to: this practice helps to understand the answer."),
		).toBeVisible();
		await expect(
			canvas.getByText(
				"A question, a Check and a Finding name this practice, so it cannot be deleted. To hide it from members, archive it.",
			),
		).toBeVisible();
	},
});

/** Nothing names the practice, so nothing is said about Delete. */
export const NoQuestion = meta.story({
	args: { entry: { ...reviewable, namedBy: [] }, state: { status: "ready", criteria: [] } },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("No question names this practice.")).toBeVisible();
		await expect(canvas.queryByText(/^Based on:/u)).toBeNull();
		await expect(canvas.queryByText(/cannot be deleted/u)).toBeNull();
	},
});

/** The list has the Workflow versions in use only. An earlier version can still stop a delete. */
export const NamedByAnEarlierVersion = meta.story({
	args: {
		entry: { ...reviewable, namedBy: ["CRITERION"] },
		state: { status: "ready", criteria: [] },
	},
	play: async ({ canvas }) => {
		await expect(
			canvas.getByText(
				"No question of a Workflow version in use names this practice. A question of an earlier version does.",
			),
		).toBeVisible();
		await expect(
			canvas.getByText(/^A question names this practice, so it cannot be deleted\./u),
		).toBeVisible();
	},
});

/** An archived practice is hidden already, so the line does not point to Archive. */
export const Archived = meta.story({
	args: {
		entry: entryByKey("test-what-you-change"),
		state: { status: "ready", criteria: [] },
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("No question names this practice.")).toBeVisible();
		await expect(
			canvas.getByText("A Check names this practice, so it cannot be deleted."),
		).toBeVisible();
	},
});

export const Competency = meta.story({
	args: {
		entry: { ...entryByKey("limiting-work-to-one-thing"), namedBy: ["CRITERION"] },
		state: { status: "ready", criteria: entryCriteria.slice(2) },
	},
	play: async ({ canvas }) => {
		await expect(
			canvas.getByText(
				"The questions that a Review asks about the work and that name this competency.",
			),
		).toBeVisible();
		await expect(canvas.getAllByRole("listitem")[0]).toHaveTextContent("Based on this competency");
	},
});

const longQuestion =
	"Can a reviewer who joins the team next quarter read the whole change in one sitting and say what it does without asking its author?";

/** A long question and a long Workflow name wrap. */
export const LongText = meta.story({
	args: {
		state: {
			status: "ready",
			criteria: entryCriteria.map((criterion) => ({
				...criterion,
				question: longQuestion,
				workflow: { ...criterion.workflow, name: `${criterion.workflow.name}: ${longQuestion}` },
			})),
		},
	},
	globals: { viewport: { value: "reflow" } },
	play: async ({ canvas }) => {
		await expect(canvas.getAllByRole("listitem")).toHaveLength(3);
		await expectNoPageOverflow();
	},
});

/** The line about Delete comes from the entry, so it does not wait for the questions. */
export const Loading = meta.story({
	args: { state: { status: "loading" } },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("region", { name: "Loading the questions" })).toBeVisible();
		await expect(canvas.getByText(/cannot be deleted/u)).toBeVisible();
	},
});

export const LoadError = meta.story({
	args: { state: { status: "error", error: { status: 500 }, pending: false, onRetry: fn() } },
	play: async ({ args, canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Retry" }));
		await expect(args.state.status === "error" && args.state.onRetry).toHaveBeenCalledOnce();
	},
});

/** The server refuses the read of a member. */
export const NoPermission = meta.story({
	args: { state: { status: "error", error: { status: 403 }, pending: false, onRetry: fn() } },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("alert")).toBeVisible();
		await expect(canvas.queryByRole("button", { name: "Retry" })).toBeNull();
	},
});
