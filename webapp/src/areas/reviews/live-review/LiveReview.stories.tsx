import { expect, fn, screen, within } from "storybook/test";
import preview from "#.storybook/preview";
import { StepRecord } from "@/areas/reviews/admin/workflows/StepRecord";
import { withWidePage } from "@/stories/decorators";
import { expectNoPageOverflow } from "@/stories/reflow";
import { Stateful } from "@/stories/stateful";
import { exampleReview } from "./live-review-examples";
import { LiveReview, type LiveReviewState } from "./LiveReview";

const ready = (review: ReturnType<typeof exampleReview>): LiveReviewState => ({
	status: "ready",
	review,
});

const action = () => ({ pending: false, run: fn() });

const meta = preview.meta({
	component: LiveReview,
	parameters: {
		layout: "fullscreen",
		docs: {
			description: {
				component:
					"One Hephaestus review, while it runs and after it. The summary says what was reviewed and what was found. Review results has one row for each practice and one column for each workflow. Workflow runs puts every step on one time axis. The list of parts says what the review read. A result, a step, or a part opens beside them with its evidence.",
			},
		},
	},
	decorators: [withWidePage],
	args: {
		state: ready(exampleReview({ at: 128 })),
		onSelect: fn(),
		cancel: action(),
		repeat: action(),
		note: { pending: false, run: fn() },
	},
	render: (args) => (
		<Stateful initial={args.selected}>
			{(selected, setSelected) => (
				<LiveReview
					{...args}
					selected={selected}
					onSelect={(next) => {
						args.onSelect(next);
						setSelected(next);
					}}
				/>
			)}
		</Stateful>
	),
});

/** Two workflows run at the same time. One problem is already recorded. */
export const Running = meta.story({
	play: async ({ args, canvas, userEvent, step }) => {
		const results = within(canvas.getByRole("table", { name: "Review results" }));
		await expect(
			results.getByRole("button", { name: "Handle missing values · Default · Not met" }),
		).toBeVisible();
		await expect(canvas.getByText("Running for")).toBeVisible();

		await step("A check that still runs opens with its step", async () => {
			await userEvent.click(
				results.getByRole("button", { name: "Protect personal data · Default · Running" }),
			);
			await expect(args.onSelect).toHaveBeenLastCalledWith({
				kind: "check",
				id: "default/personal",
			});
			const details = within(canvas.getByRole("region", { name: "Details" }));
			await expect(
				details.getByRole("heading", { name: "Protect personal data" }),
			).toBeVisible();
			await userEvent.click(details.getByRole("button", { name: "Close details" }));
			await expect(canvas.queryByRole("region", { name: "Details" })).toBeNull();
		});

		await step("Cancel asks first", async () => {
			await userEvent.click(canvas.getByRole("button", { name: "Cancel review" }));
			const dialog = within(await screen.findByRole("alertdialog", { name: "Cancel review?" }));
			await userEvent.click(dialog.getByRole("button", { name: "Cancel review" }));
			await expect(args.cancel?.run).toHaveBeenCalledOnce();
		});
	},
});

/** The review waits for a free place. No workflow has started. */
export const Queued = meta.story({
	args: { state: ready(exampleReview({ at: 0, state: "queued" })) },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("2 reviews are ahead of this one.")).toBeVisible();
		await expect(canvas.queryByRole("table", { name: "Review results" })).toBeNull();
		await expect(canvas.queryByRole("textbox", { name: "Note to the review" })).toBeNull();
	},
});

/** The review ended with two problems. The open problem shows its evidence and its stored record. */
export const FinishedWithProblems = meta.story({
	args: {
		state: ready(exampleReview()),
		selected: { kind: "check", id: "default/missing" },
		record: (
			<StepRecord
				value={JSON.stringify({
					kind: "agent",
					prompt: "Check that the change handles missing values.",
					input: { evidence: [] },
					output: {
						kind: "result",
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
		const details = within(canvas.getByRole("region", { name: "Details" }));
		await expect(
			details.getByText("Return false when the arrival is missing, and add that case to the tests."),
		).toBeVisible();
		await expect(canvas.getByRole("button", { name: "Run again" })).toBeVisible();
		await expect(canvas.queryByRole("button", { name: "Cancel review" })).toBeNull();

		await userEvent.click(details.getByRole("button", { name: /overnight\.ts · Line 43/u }));
		await expect(args.onSelect).toHaveBeenLastCalledWith({
			kind: "part",
			id: "packages/timetable/src/overnight.ts",
		});
	},
});

/** Every practice that applies is met. */
export const AllMet = meta.story({
	args: { state: ready(exampleReview({ allMet: true })) },
	play: async ({ canvas }) => {
		const results = within(canvas.getByRole("table", { name: "Review results" }));
		await expect(results.queryByRole("button", { name: /Not met/u })).toBeNull();
		await expect(results.getAllByRole("button", { name: /· Met$/u })).toHaveLength(10);
	},
});

/** One check reached its time limit. Its practice is not reviewed, and the other results stay. */
export const StepFailed = meta.story({
	args: { state: ready(exampleReview({ failed: "default/personal/judge" })) },
	play: async ({ canvas }) => {
		const results = within(canvas.getByRole("table", { name: "Review results" }));
		await expect(
			results.getByRole("button", { name: "Protect personal data · Default · Not reviewed" }),
		).toBeVisible();
		const runs = within(canvas.getByRole("table", { name: "Workflow runs" }));
		await expect(runs.getByText("Failed")).toBeVisible();
	},
});

/** A person canceled the review. Results that were recorded before stay. */
export const Canceled = meta.story({
	args: { state: ready(exampleReview({ at: 128, state: "stopped" })) },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("button", { name: "Run again" })).toBeVisible();
		await expect(canvas.queryByRole("textbox", { name: "Note to the review" })).toBeNull();
		const results = within(canvas.getByRole("table", { name: "Review results" }));
		await expect(
			results.getByRole("button", { name: "Handle missing values · Default · Not met" }),
		).toBeVisible();
	},
});

/** The request to cancel is sent, and the workflows end their current step. */
export const Canceling = meta.story({
	args: { state: ready(exampleReview({ at: 128, state: "stopping" })) },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("button", { name: "Canceling…" })).toBeVisible();
	},
});

/** The tool did not return one file. The practice that needs it has no outcome, and the part says why. */
export const PartialEvidence = meta.story({
	args: {
		state: ready(exampleReview({ partial: true })),
		selected: { kind: "part", id: "seed" },
	},
	play: async ({ canvas }) => {
		const details = within(canvas.getByRole("region", { name: "Details" }));
		await expect(details.getByText("Couldn’t load")).toBeVisible();
		await expect(details.getByText("GitHub did not return this file")).toBeVisible();
		const results = within(canvas.getByRole("table", { name: "Review results" }));
		await expect(
			results.getByRole("button", {
				name: "Protect personal data · Default · Could not determine",
			}),
		).toBeVisible();
	},
});

/** The same review of a GitLab merge request, with GitLab's words for its parts and versions. */
export const MergeRequest = meta.story({
	args: { state: ready(exampleReview({ tool: "gitlab" })) },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("heading", { name: "Changes" })).toBeVisible();
		await expect(canvas.getByText("Version 4")).toBeVisible();
	},
});

/** A reader who may not cancel, repeat, or send a note, and who sees no cost. */
export const ReadOnly = meta.story({
	args: {
		state: ready(exampleReview({ at: 128, member: true })),
		cancel: undefined,
		repeat: undefined,
		note: undefined,
	},
	play: async ({ canvas }) => {
		await expect(canvas.queryByRole("button", { name: "Cancel review" })).toBeNull();
		await expect(canvas.queryByText("Cost")).toBeNull();
		await expect(canvas.queryByRole("textbox", { name: "Note to the review" })).toBeNull();
	},
});

/** The live connection dropped. The page keeps the last state that it read. */
export const Reconnecting = meta.story({
	args: { reconnecting: true },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("status")).toHaveTextContent("Reconnecting…");
	},
});

export const Loading = meta.story({
	args: { state: { status: "loading" } },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("status", { name: "Loading review…" })).toBeVisible();
	},
});

export const LoadFailed = meta.story({
	args: {
		state: { status: "error", error: new Error("Network error"), onRetry: fn(), pending: false },
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Couldn’t load this review")).toBeVisible();
	},
});

/** On a phone each table row becomes a block, and an open result takes the place of the lists. */
export const Phone = meta.story({
	globals: { viewport: { value: "phone390" } },
	parameters: { chromatic: { viewports: [390] } },
	play: async ({ canvas, userEvent }) => {
		await expectNoPageOverflow();
		const results = within(canvas.getByRole("table", { name: "Review results" }));
		await userEvent.click(
			results.getByRole("button", { name: "Handle missing values · Default · Not met" }),
		);
		await expect(canvas.getByRole("region", { name: "Details" })).toBeVisible();
		await expect(canvas.getByRole("table", { name: "Review results" })).not.toBeVisible();
		await expectNoPageOverflow();
	},
});
