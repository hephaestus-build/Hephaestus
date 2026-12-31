import { expect, fn, screen, waitFor, within } from "storybook/test";
import preview from "#.storybook/preview";
import { StepRecord } from "@/areas/reviews/admin/workflows/StepRecord";
import { withWidePage } from "@/stories/decorators";
import { expectNoOverflowingElement } from "@/stories/reflow";
import { Stateful } from "@/stories/stateful";
import { deferred } from "@/test/async";
import { exampleReview } from "./live-review-fixtures";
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
			await expect(details.getByRole("heading", { name: "Protect personal data" })).toBeVisible();
			await userEvent.click(details.getByRole("button", { name: "Close details" }));
			await expect(canvas.queryByRole("region", { name: "Details" })).toBeNull();
		});

		await step("Cancel asks first", async () => {
			await userEvent.click(canvas.getByRole("button", { name: "Cancel review" }));
			const dialog = within(await screen.findByRole("alertdialog", { name: "Cancel review?" }));
			await userEvent.click(dialog.getByRole("button", { name: "Cancel review" }));
			await expect(args.cancel.run).toHaveBeenCalledOnce();
		});
	},
});

let cancelAnswer = deferred();

/** With the keyboard only: Escape closes the question, and a confirmed cancel moves focus to Run again. */
export const CancelByKeyboard = meta.story({
	parameters: { chromatic: { disableSnapshot: true } },
	beforeEach: () => {
		cancelAnswer = deferred();
	},
	render: (args) => (
		<Stateful initial={{ pending: false, canceled: false }}>
			{({ pending, canceled }, set) => (
				<LiveReview
					{...args}
					state={ready({
						...exampleReview({ at: 128 }),
						...(canceled && { state: "stopped" as const }),
					})}
					cancel={{
						pending,
						run: () => {
							set({ pending: true, canceled: false });
							void cancelAnswer.promise.then(() => set({ pending: false, canceled: true }));
						},
					}}
				/>
			)}
		</Stateful>
	),
	play: async ({ canvas, userEvent }) => {
		const cancel = canvas.getByRole("button", { name: "Cancel review" });
		cancel.focus();
		await userEvent.keyboard("{Enter}");
		const confirm = within(await screen.findByRole("alertdialog", { name: "Cancel review?" }));
		await waitFor(async () =>
			expect(confirm.getByRole("button", { name: "Keep running" })).toHaveFocus(),
		);
		await userEvent.keyboard("{Escape}");
		await waitFor(async () => expect(cancel).toHaveFocus());

		await userEvent.keyboard("{Enter}");
		const again = within(await screen.findByRole("alertdialog", { name: "Cancel review?" }));
		await waitFor(async () =>
			expect(again.getByRole("button", { name: "Keep running" })).toHaveFocus(),
		);
		await userEvent.tab();
		await userEvent.keyboard("{Enter}");
		// The button keeps focus until the answer comes, and only then leaves.
		await waitFor(async () =>
			expect(canvas.getByRole("button", { name: "Canceling…" })).toHaveFocus(),
		);
		cancelAnswer.resolve();
		await waitFor(async () =>
			expect(canvas.getByRole("button", { name: "Run again" })).toHaveFocus(),
		);
	},
});

/** The review waits for a free place. No workflow has started. */
export const Queued = meta.story({
	args: { state: ready(exampleReview({ at: 0, state: "queued" })) },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("2 reviews are ahead of this one.")).toBeVisible();
		await expect(canvas.queryByRole("table", { name: "Review results" })).toBeNull();
		await expect(canvas.queryByText(/read in full/u)).toBeNull();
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
			details.getByText(
				"Return false when the arrival is missing, and add that case to the tests.",
			),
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

/** The review ended before it could look at the work. It says nothing about the work. */
export const Failed = meta.story({
	args: {
		state: ready({ ...exampleReview({ at: 0, state: "queued" }), state: "failed" }),
		cancel: undefined,
	},
	play: async ({ canvas }) => {
		const summary = within(canvas.getByRole("region", { name: "Summary" }));
		await expect(summary.getByText("Failed")).toBeVisible();
		await expect(canvas.queryByRole("table", { name: "Review results" })).toBeNull();
		await expect(canvas.queryByText(/Not met/u)).toBeNull();
	},
});

const retryRuns = fn();

const notLoaded = () => {
	const review = exampleReview();
	return { ...review, checks: [], runs: review.runs.map((run) => ({ ...run, steps: [] })) };
};

/** The review was read and the history of its runs was not: the page keeps what it knows. */
export const RunsNotLoaded = meta.story({
	args: {
		state: {
			status: "ready",
			review: notLoaded(),
			runsFailure: {
				read: false,
				error: { status: 500 },
				pending: false,
				onRetry: retryRuns,
			},
		},
		cancel: undefined,
	},
	play: async ({ canvas, userEvent }) => {
		await expect(canvas.getByRole("region", { name: "Summary" })).toBeVisible();
		await expect(canvas.getByText("Couldn’t load the workflow runs")).toBeVisible();
		await expect(canvas.queryByRole("table", { name: "Review results" })).toBeNull();
		await userEvent.click(canvas.getByRole("button", { name: /^Retry/u }));
		await expect(retryRuns).toHaveBeenCalledOnce();
	},
});

/** The history of the run expired: the results stay, and the page says that the steps are not available. */
export const StepsNotAvailable = meta.story({
	args: {
		state: {
			status: "ready",
			review: { ...exampleReview(), runs: notLoaded().runs },
			unavailableRuns: 1,
		},
		cancel: undefined,
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("table", { name: "Review results" })).toBeVisible();
		await expect(canvas.getByText("The steps of one run are not available.")).toBeVisible();
		await expect(canvas.queryByRole("button", { name: /^Retry/u })).toBeNull();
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

/**
 * One check reached its time limit. Its practice is not reviewed. The workflow run goes on, and the
 * other results and their feedback stay.
 */
export const StepFailed = meta.story({
	args: { state: ready(exampleReview({ failed: "default/personal/judge" })) },
	play: async ({ canvas, userEvent }) => {
		const summary = within(canvas.getByRole("region", { name: "Summary" }));
		// The review ran to its end, but it is not complete: one practice has no result.
		await expect(summary.getByText("Partial")).toBeVisible();
		await expect(summary.queryByText("Complete")).toBeNull();
		await expect(summary.getByText("1 practice not reviewed")).toBeVisible();
		// One workflow has a price, the other has none. The known price is not hidden.
		await expect(summary.getByText("Price of 1 workflow unavailable")).toBeVisible();
		await expect(summary.queryByText("Price unavailable")).toBeNull();
		const results = within(canvas.getByRole("table", { name: "Review results" }));
		await expect(
			results.getByRole("button", { name: "Protect personal data · Default · Not reviewed" }),
		).toBeVisible();
		// The workflow run did not fail: each practice closes on its own.
		const runs = within(canvas.getByRole("table", { name: "Workflow runs" }));
		await expect(runs.queryByText("Failed")).toBeNull();
		// The step that holds the checks ended, and it opens by itself to show the check that failed.
		const steps = within(canvas.getByRole("treegrid", { name: "Steps" }));
		await expect(steps.getByRole("rowheader", { name: /Check practices.*7 of 8/u })).toBeVisible();
		await expect(
			steps.getByRole("rowheader", { name: /Protect personal data.*Failed/u }),
		).toBeVisible();
		// The step after the checks ran.
		await expect(
			steps.getByRole("rowheader", { name: /Write the feedback/u }),
		).not.toHaveTextContent("Skipped");

		await userEvent.click(
			results.getByRole("button", { name: "Protect personal data · Default · Not reviewed" }),
		);
		const details = within(canvas.getByRole("region", { name: "Details" }));
		await expect(details.getByText("The time limit was reached.")).toBeVisible();
	},
});

/** An open workflow run lists its steps, and a step opens from the list. */
export const RunDetails = meta.story({
	args: {
		state: ready(exampleReview({ failed: "default/personal/judge" })),
		selected: { kind: "run", id: "default" },
	},
	play: async ({ args, canvas, userEvent }) => {
		const details = within(canvas.getByRole("region", { name: "Details" }));
		await expect(details.getByText("Workflow run")).toBeVisible();
		await expect(details.getByText("Duration")).toBeVisible();
		await userEvent.click(details.getByRole("button", { name: "Write the feedback" }));
		await expect(args.onSelect).toHaveBeenLastCalledWith(
			expect.objectContaining({ kind: "step", run: "default" }),
		);
	},
});

/** The review found nothing in this part of the work. */
export const PartWithoutProblems = meta.story({
	args: { state: ready(exampleReview()), selected: { kind: "part", id: "description" } },
	play: async ({ canvas }) => {
		const details = within(canvas.getByRole("region", { name: "Details" }));
		await expect(details.getByText("No problems here")).toBeVisible();
	},
});

/** A person canceled the review. Results that were recorded before stay. */
export const Canceled = meta.story({
	args: { state: ready(exampleReview({ at: 128, state: "stopped" })) },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("button", { name: "Run again" })).toBeVisible();
		const results = within(canvas.getByRole("table", { name: "Review results" }));
		await expect(
			results.getByRole("button", { name: "Handle missing values · Default · Not met" }),
		).toBeVisible();
	},
});

/** Run again starts with one press. Beside it, a reader can give the new review a question. */
export const RunAgainWithQuestion = meta.story({
	args: { state: ready(exampleReview({ at: 128, state: "stopped" })) },
	play: async ({ args, canvas, userEvent, step }) => {
		await step("Ask a question for the new review", async () => {
			await userEvent.click(canvas.getByRole("button", { name: "Run again with a question" }));
			const dialog = within(
				await screen.findByRole("dialog", { name: "Run again with a question" }),
			);
			await userEvent.type(
				dialog.getByRole("textbox", { name: /Question for the new review/u }),
				"Is the arrival date tested?",
			);
			await userEvent.click(dialog.getByRole("button", { name: "Run again" }));
			await expect(args.repeat.run).toHaveBeenCalledWith("Is the arrival date tested?");
		});
	},
});

/** The tool did not confirm the comment of the review. A person who may decide says whether it is on the work. */
export const CommentNotConfirmed = meta.story({
	args: {
		state: ready(exampleReview({ unconfirmed: true })),
		settle: { run: fn(), failed: "We could not save your answer." },
	},
	play: async ({ args, canvas, userEvent }) => {
		await expect(canvas.getByText("Was this comment posted?")).toBeVisible();
		await expect(canvas.getByRole("link", { name: /Open in GitHub/u })).toBeVisible();
		await expect(canvas.getByRole("alert")).toHaveTextContent("We could not save your answer.");
		await userEvent.click(canvas.getByRole("button", { name: "It was posted" }));
		await expect(args.settle?.run).toHaveBeenLastCalledWith("w-3f", true);
		await userEvent.click(canvas.getByRole("button", { name: "It was not posted" }));
		await expect(args.settle?.run).toHaveBeenLastCalledWith("w-3f", false);
	},
});

/** Every other reader sees that the comment is not confirmed, and gets no question. */
export const CommentNotConfirmedReadOnly = meta.story({
	args: { state: ready(exampleReview({ unconfirmed: true })), cancel: undefined },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Comment not confirmed yet")).toBeVisible();
		await expect(canvas.queryByRole("button", { name: "It was posted" })).toBeNull();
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
		await expect(canvas.getByText(/Lines 1–400 of 1,280/u)).toBeVisible();
		await expect(canvas.getByText(/Generated file/u)).toBeVisible();
		await expect(canvas.getByText(/\d+ of \d+ read in full/u)).toBeVisible();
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

/** A reader who may not cancel or repeat, and who sees no cost and no version of the workflow. */
export const ReadOnly = meta.story({
	args: {
		state: ready(exampleReview({ at: 128, member: true })),
		cancel: undefined,
		repeat: undefined,
	},
	play: async ({ canvas }) => {
		await expect(canvas.queryByRole("button", { name: "Cancel review" })).toBeNull();
		await expect(canvas.queryByText("Cost")).toBeNull();
		const runs = within(canvas.getByRole("table", { name: "Workflow runs" }));
		await expect(runs.queryByText("Version")).toBeNull();
	},
});

/** The live connection dropped. The page keeps the last state that it read. */
export const Reconnecting = meta.story({
	args: {
		reconnecting: true,
		state: {
			status: "ready",
			review: exampleReview({ at: 128 }),
			runsFailure: { read: true, error: { status: 500 }, pending: false, onRetry: fn() },
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Reconnecting…")).toBeVisible();
		await expect(
			canvas.getByText("We could not refresh the workflow runs. They show the last known state."),
		).toBeVisible();
	},
});

export const Loading = meta.story({
	args: { state: { status: "loading" } },
	play: async ({ canvas }) => {
		await expect(await canvas.findByText("Loading review…")).toBe(canvas.getByRole("status"));
	},
});

const retryReview = fn();

export const LoadFailed = meta.story({
	args: {
		state: {
			status: "error",
			error: new Error("Network error"),
			onRetry: retryReview,
			pending: false,
		},
	},
	play: async ({ canvas, userEvent }) => {
		await expect(canvas.getByText("Couldn’t load this review")).toBeVisible();
		await userEvent.click(canvas.getByRole("button", { name: /^Retry/u }));
		await expect(retryReview).toHaveBeenCalledOnce();
	},
});

/** On a phone each table row becomes a block, and an open result takes the place of the lists. */
export const Phone = meta.story({
	globals: { viewport: { value: "phone390" } },
	parameters: { chromatic: { viewports: [390] } },
	play: async ({ canvas, userEvent }) => {
		await expectNoOverflowingElement();
		const results = within(canvas.getByRole("table", { name: "Review results" }));
		await userEvent.click(
			results.getByRole("button", { name: "Handle missing values · Default · Not met" }),
		);
		await expect(canvas.getByRole("region", { name: "Details" })).toBeVisible();
		await expect(canvas.queryByRole("table", { name: "Review results" })).toBeNull();
		await expectNoOverflowingElement();
	},
});
