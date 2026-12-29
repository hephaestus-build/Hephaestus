import { expect, within } from "storybook/test";
import preview from "#.storybook/preview";

import { REVIEW_STEP_REASON_SENTENCES } from "@/areas/reviews/vocabulary/review-step-defs";
import { withStandardPage } from "@/stories/decorators";
import { expectNoPageOverflow } from "@/stories/reflow";

import { reviewStep, reviewSteps } from "./review-step-fixtures";
import { ReviewStepList, STEPS_OPEN } from "./ReviewStepList";

const meta = preview.meta({
	component: ReviewStepList,
	parameters: { layout: "padded" },
	decorators: [withStandardPage],
	tags: ["autodocs"],
	args: { steps: reviewSteps },
});

/** One workflow that checks two practices with one shared read. */
export const Default = meta.story({
	play: async ({ canvas }) => {
		const inside = within(canvas.getByRole("list", { name: "Steps inside check-change" }));
		const rows = inside.getAllByRole("listitem");
		await expect(rows).toHaveLength(3);
		await expect(rows[0]).toHaveTextContent(
			/read-linked-issue.*Done.*Reading the linked issue.*Reads the work.*Ran for 2 s/u,
		);
		await expect(rows[1]).toHaveTextContent(/check-practice.*Name the linked issue.*Ran for 41 s/u);
		await expect(rows[2]).toHaveTextContent(
			/check-practice.*Say how to verify the change.*Ran for 42 s/u,
		);
	},
});

/** Two practices with one key in a package each get a run of their own. The four kinds of a step stand in it. */
export const TwoRunsOfOneWorkflow = meta.story({
	args: {
		steps: [
			reviewStep("check-change[1]", { kind: "WORKFLOW" }),
			reviewStep("check-change[1]/read-linked-issue", { kind: "READ" }),
			reviewStep("check-change[1]/compare-files", { kind: "CODE" }),
			reviewStep("check-change[1]/check-practice", { kind: "AGENT" }),
			reviewStep("check-change[4]", { kind: "WORKFLOW" }),
		],
	},
	play: async ({ canvas }) => {
		const [first, read, code, agent, second] = canvas.getAllByRole("listitem");
		await expect(first).toHaveTextContent(/check-change.*Run 1.*Workflow/u);
		await expect(read).toHaveTextContent(/Reads the work/u);
		await expect(code).toHaveTextContent(/Runs code/u);
		await expect(agent).toHaveTextContent(/Asks an agent/u);
		await expect(second).toHaveTextContent(/check-change.*Run 2/u);
	},
});

/** A running step has a start and no length. */
export const Running = meta.story({
	args: {
		steps: [
			reviewStep("read-linked-issue", { kind: "READ" }),
			reviewStep("check-practice", { state: "RUNNING", endedAt: null, contents: "NONE" }),
		],
	},
	play: async ({ canvas }) => {
		const running = canvas.getAllByRole("listitem")[1];
		await expect(running).toHaveTextContent(/Running.*Started/u);
		await expect(running).not.toHaveTextContent(/Ran for/u);
	},
});

export const Failed = meta.story({
	args: {
		steps: [reviewStep("check-practice", { state: "FAILED", reason: "TIMED_OUT" })],
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText(REVIEW_STEP_REASON_SENTENCES.TIMED_OUT)).toBeVisible();
	},
});

/** The attempt of the first step ended before it did. A new attempt kept the check and started the workflow again. */
export const AfterALostAttempt = meta.story({
	args: {
		steps: [
			reviewStep("check-change/check-practice"),
			reviewStep("read-linked-issue", { state: "INTERRUPTED", endedAt: null, contents: "NONE" }),
			reviewStep("check-change", { kind: "WORKFLOW", attempt: 1 }),
		],
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Interrupted")).toBeVisible();
		const inside = within(canvas.getByRole("list", { name: "Steps inside check-change" }));
		await expect(inside.getAllByRole("listitem")).toHaveLength(1);
	},
});

export const Cancelled = meta.story({
	args: { steps: [reviewStep("check-practice", { state: "CANCELLED", contents: "NONE" })] },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Canceled")).toBeVisible();
	},
});

/** A long loop shows its first rounds, and says how many of the others failed. */
export const ManyRounds = meta.story({
	args: {
		steps: [
			reviewStep("check-files", { kind: "WORKFLOW" }),
			...Array.from({ length: 40 }, (_, index) =>
				reviewStep(
					`check-files/judge[${index + 1}]`,
					index === 30 ? { state: "FAILED", reason: "LIMIT" } : {},
				),
			),
		],
	},
	play: async ({ canvas, userEvent }) => {
		const rounds = within(canvas.getByRole("list", { name: "Steps inside check-files" }));
		await expect(rounds.getAllByRole("listitem")[9]).toHaveTextContent(/judge.*Round 10/u);
		await expect(rounds.getAllByRole("listitem")).toHaveLength(STEPS_OPEN);
		await userEvent.click(canvas.getByRole("button", { name: "Show 30 more steps, 1 failed" }));
		await expect(rounds.getAllByRole("listitem")).toHaveLength(40);
		await userEvent.click(canvas.getByRole("button", { name: "Show fewer steps" }));
		await expect(rounds.getAllByRole("listitem")).toHaveLength(STEPS_OPEN);
	},
});

export const NestedFailure = meta.story({
	args: {
		steps: [
			...Array.from({ length: 12 }, (_, i) => reviewStep(`check[${i}]`)),
			...Array.from({ length: 12 }, (_, i) =>
				reviewStep(
					`check[11]/read[${i}]`,
					i === 11 ? { state: "FAILED", label: "Read the last file" } : {},
				),
			),
		],
	},
	play: async ({ canvas, userEvent }) => {
		await expect(canvas.queryByText("Read the last file")).toBeNull();
		await userEvent.click(canvas.getByRole("link", { name: "First failure" }));
		const failure = canvas.getByText("Read the last file").closest("li");
		await expect(failure).toHaveFocus();
		await expect(failure).toHaveAttribute("id", window.location.hash.slice(1));
	},
});

export const Dark = meta.story({
	parameters: { chromatic: { disableSnapshot: true } },
	globals: { theme: "dark" },
});

/** The longest name that a step can have wraps inside a narrow page. */
export const Reflow = meta.story({
	parameters: { chromatic: { disableSnapshot: true } },
	globals: { viewport: { value: "reflow" } },
	args: {
		steps: [
			reviewStep("check-change", { kind: "WORKFLOW" }),
			reviewStep(`check-change/${"a".repeat(64)}[12]`),
		],
	},
	play: async () => {
		await expectNoPageOverflow();
	},
});
