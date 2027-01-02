import { expect, fn } from "storybook/test";
import preview from "#.storybook/preview";
import { exampleReview, exampleWorkflowReview } from "@/app/live-review-example";
import { Button } from "@/components/ui/button";
import { StepRecord } from "@/modules/evaluation/traces/StepRecord";
import { ReviewDetail } from "./ReviewDetail";

const meta = preview.meta({
	component: ReviewDetail,
	parameters: { layout: "padded" },
	args: {
		review: exampleReview(),
		selected: { kind: "check", id: "default/missing" },
		onSelect: fn(),
	},
});

/** A check that found a problem shows its evidence, its next step and its stored record. */
export const CheckWithProblem = meta.story({
	args: {
		record: (
			<StepRecord
				value={JSON.stringify({
					kind: "agent",
					prompt: "Check that the change handles missing values.",
					input: { evidence: [] },
					output: {
						kind: "check",
						judgment: {
							summary: "A trip with no arrival time counts as an overnight trip.",
							outcome: "NOT_MET",
							evidence: [
								{
									quotes: [
										{
											source: "diff",
											revision: "c86e439",
											from: 43,
											to: 43,
											quote: "return arrival <= departure;",
										},
									],
								},
							],
						},
					},
				})}
			/>
		),
	},
	play: async ({ args, canvas, userEvent }) => {
		await expect(canvas.getByRole("heading", { name: "Handle missing values" })).toBeVisible();
		await expect(
			canvas.getByText("Return false when the arrival is missing, and add that case to the tests."),
		).toBeVisible();
		await userEvent.click(canvas.getByRole("button", { name: "Close details" }));
		await expect(args.onSelect).toHaveBeenLastCalledWith();
	},
});

/** The step behind a check still works, so its time grows. */
export const CheckRunning = meta.story({
	args: {
		review: exampleReview({ at: 128 }),
		selected: { kind: "check", id: "default/personal" },
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("heading", { name: "Protect personal data" })).toBeVisible();
		await expect(canvas.getByText("Running for")).toBeVisible();
	},
});

/** A check that ended without a result says why. It says nothing about the work. */
export const CheckFailed = meta.story({
	args: {
		review: exampleReview({ failed: "default/personal/judge" }),
		selected: { kind: "check", id: "default/personal" },
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("The time limit was reached.")).toBeVisible();
		await expect(canvas.queryByText("Not met")).toBeNull();
	},
});

/** An open workflow run lists its steps, and a step opens from the list. */
export const WorkflowRun = meta.story({
	args: {
		review: exampleReview({ failed: "default/personal/judge" }),
		selected: { kind: "run", id: "default" },
	},
	play: async ({ args, canvas, userEvent }) => {
		await expect(canvas.getByText("Workflow run")).toBeVisible();
		await expect(canvas.getByText("Duration")).toBeVisible();
		await userEvent.click(canvas.getByRole("button", { name: "Write the feedback" }));
		await expect(args.onSelect).toHaveBeenLastCalledWith(
			expect.objectContaining({ kind: "step", run: "default" }),
		);
	},
});

/** A person asks the workflow of an ended run again. */
export const RunAgain = meta.story({
	args: {
		review: exampleWorkflowReview(),
		selected: { kind: "run", id: "default" },
		runActions: (run) => <Button size="sm" variant="outline">{`Run ${run.name} again`}</Button>,
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("button", { name: "Run Default again" })).toBeVisible();
	},
});
