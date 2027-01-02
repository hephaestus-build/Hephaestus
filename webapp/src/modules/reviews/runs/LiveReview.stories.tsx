import { expect, fn, screen, waitFor, within } from "storybook/test";
import preview from "#.storybook/preview";
import { exampleReview, exampleWorkflowReview } from "@/app/live-review-example";
import { Button } from "@/components/ui/button";
import { withWidePage } from "@/stories/decorators";
import { expectNoOverflowingElement } from "@/stories/reflow";
import { Stateful } from "@/stories/stateful";
import { deferred } from "@/test/async";
import { LiveReview, type LiveReviewState } from "./LiveReview";
import { questionFormLoader } from "./question-form-loader";
import type { Selection } from "./shared/live-review";

const ready = (review: ReturnType<typeof exampleReview>): LiveReviewState => ({
	status: "ready",
	review,
});

/** Stands in for the section that the page supplies. `ReviewDetail` has its own stories. */
function OpenDetail({
	review,
	selected,
	onClose,
}: {
	review: ReturnType<typeof exampleReview>;
	selected: Selection;
	onClose: () => void;
}) {
	const check = review.checks.find(({ id }) => id === selected.id);
	return (
		<div className="flex items-start justify-between gap-3">
			<h2 className="text-base font-semibold">{check?.practiceName ?? selected.id}</h2>
			<Button size="sm" variant="ghost" onClick={onClose}>
				Close details
			</Button>
		</div>
	);
}

const action = () => ({ pending: false, run: fn() });

/** The second run waits 95 seconds for a pipeline before its own steps. */
function withWait(review: ReturnType<typeof exampleReview>): typeof review {
	return {
		...review,
		runs: review.runs.map((run) => {
			const start = run.span?.start;
			return run.id === "tests" && start !== undefined
				? {
						...run,
						steps: [
							{
								id: "pipeline",
								name: "Wait for the pipeline",
								kind: "wait" as const,
								state: "finished" as const,
								span: { start, end: start + 95_000 },
							},
							...run.steps,
						],
					}
				: run;
		}),
	};
}

const meta = preview.meta({
	component: LiveReview,
	parameters: {
		layout: "fullscreen",
		docs: {
			description: {
				component:
					"One Hephaestus review, while it runs and after it. The summary says what was reviewed and what was found. Review checks has one row for each practice and one column for each workflow. Workflow runs puts every step on one time axis. Comments on the work says what Hephaestus posted there. A result or a step opens beside them with its evidence.",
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
			{(selected, setSelected) => {
				const select = (next?: Selection) => {
					args.onSelect(next);
					setSelected(next);
				};
				return (
					<LiveReview
						{...args}
						selected={selected}
						onSelect={select}
						detail={
							selected &&
							args.state.status === "ready" && (
								<OpenDetail
									review={args.state.review}
									selected={selected}
									onClose={() => select()}
								/>
							)
						}
					/>
				);
			}}
		</Stateful>
	),
});

/** Two workflows run at the same time. One problem is already recorded. */
export const Running = meta.story({
	play: async ({ args, canvas, userEvent, step }) => {
		const checks = within(canvas.getByRole("table", { name: "Review checks" }));
		await expect(
			checks.getByRole("button", { name: "Handle missing values · Default · Not met" }),
		).toBeVisible();
		await expect(canvas.getByText("Running for")).toBeVisible();

		await step("A check that still runs opens with its step", async () => {
			await userEvent.click(
				checks.getByRole("button", { name: "Protect personal data · Default · Running" }),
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
		await expect(canvas.queryByRole("table", { name: "Review checks" })).toBeNull();
	},
});

/** The review ended with two problems. The open problem stands beside the lists. */
export const FinishedWithProblems = meta.story({
	args: {
		state: ready(exampleReview()),
		selected: { kind: "check", id: "default/missing" },
	},
	play: async ({ canvas }) => {
		const details = within(canvas.getByRole("region", { name: "Details" }));
		await expect(details.getByRole("heading", { name: "Handle missing values" })).toBeVisible();
		await expect(canvas.getByRole("table", { name: "Review checks" })).toBeVisible();
		await expect(canvas.getByRole("button", { name: "Run again" })).toBeVisible();
		await expect(canvas.queryByRole("button", { name: "Cancel review" })).toBeNull();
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
		await expect(canvas.queryByRole("table", { name: "Review checks" })).toBeNull();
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
		await expect(canvas.queryByRole("table", { name: "Review checks" })).toBeNull();
		await userEvent.click(canvas.getByRole("button", { name: /^Retry/u }));
		await expect(retryRuns).toHaveBeenCalledOnce();
	},
});

/** The history of the run expired: the checks stay, and the page says that the steps are not available. */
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
		await expect(canvas.getByRole("table", { name: "Review checks" })).toBeVisible();
		await expect(canvas.getByText("The steps of one run are not available.")).toBeVisible();
		await expect(canvas.queryByRole("button", { name: /^Retry/u })).toBeNull();
	},
});

/** Every practice that applies is met. */
export const AllMet = meta.story({
	args: { state: ready(exampleReview({ allMet: true })) },
	play: async ({ canvas }) => {
		const checks = within(canvas.getByRole("table", { name: "Review checks" }));
		await expect(checks.queryByRole("button", { name: /Not met/u })).toBeNull();
		await expect(checks.getAllByRole("button", { name: /· Met$/u })).toHaveLength(10);
		// No step failed and none waited, so no sentence stands above the steps.
		await expect(canvas.queryByText(/First failure|Longest wait/u)).toBeNull();
	},
});

/** A review of work says how each workflow ended. Its name opens its run. */
export const Workflows = meta.story({
	args: { state: ready(exampleWorkflowReview()) },
	play: async ({ args, canvas, userEvent }) => {
		const workflows = within(canvas.getByRole("list", { name: "Workflows" }));
		await expect(workflows.getAllByText("Answered")).toHaveLength(2);
		// Practices belong to a test, so a review of work neither lists nor counts them.
		await expect(canvas.queryByRole("table", { name: "Review checks" })).toBeNull();
		await expect(canvas.queryByText("Practices")).toBeNull();
		await userEvent.click(workflows.getByRole("button", { name: "Tests and failure paths" }));
		await expect(args.onSelect).toHaveBeenLastCalledWith({ kind: "run", id: "tests" });
	},
});

/** One workflow has its answer, and the review still works on the other. */
export const WorkflowStillOpen = meta.story({
	args: {
		state: ready(exampleWorkflowReview({ at: 128 }, [{ state: "ANSWERED" }, { state: "OPEN" }])),
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Not answered yet")).toBeVisible();
		// The review can still answer it, so nothing is missing yet.
		await expect(canvas.queryByText(/without a full answer/u)).toBeNull();
	},
});

/** A workflow without an answer says why. A workflow that never started has no run to open. */
export const WorkflowsWithoutAnAnswer = meta.story({
	args: {
		state: ready(
			exampleWorkflowReview({ state: "partial" }, [
				{ state: "ANSWERED", reason: "TOO_LARGE" },
				{ state: "WITHHELD", reason: "TIME_LIMIT" },
				{ state: "WITHHELD", reason: "CHECKS_PENDING" },
			]),
		),
	},
	play: async ({ canvas }) => {
		const summary = within(canvas.getByRole("region", { name: "Summary" }));
		await expect(summary.getByText("3 workflows without a full answer")).toBeVisible();
		const workflows = within(canvas.getByRole("list", { name: "Workflows" }));
		await expect(workflows.getByText("Partly answered")).toBeVisible();
		await expect(workflows.getByText("A part of the work was too large to read.")).toBeVisible();
		await expect(workflows.getByText("The time limit was reached.")).toBeVisible();
		await expect(workflows.queryByRole("button", { name: "Description of the change" })).toBeNull();
	},
});

/**
 * One check reached its time limit. Its practice is not reviewed. The workflow run goes on, and the
 * other checks and their feedback stay.
 */
export const StepFailed = meta.story({
	args: { state: ready(exampleReview({ failed: "default/personal/judge" })) },
	play: async ({ canvas }) => {
		const summary = within(canvas.getByRole("region", { name: "Summary" }));
		// The review ran to its end, but it is not complete: one practice has no result.
		await expect(summary.getByText("Partial")).toBeVisible();
		await expect(summary.queryByText("Complete")).toBeNull();
		await expect(summary.getByText("1 practice not reviewed")).toBeVisible();
		// One workflow has a price, the other has none. The known price is not hidden.
		await expect(summary.getByText("Price of 1 workflow unavailable")).toBeVisible();
		await expect(summary.queryByText("Price unavailable")).toBeNull();
		const checks = within(canvas.getByRole("table", { name: "Review checks" }));
		await expect(
			checks.getByRole("button", { name: "Protect personal data · Default · Not reviewed" }),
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
		// One sentence names the step that failed first, and its name opens the check that holds it.
		await expect(canvas.getByText(/^First failure:/u)).toHaveTextContent(
			/^First failure: Check the practice \(Protect personal data\) in Default, after \d.* s\.$/u,
		);
		// The step after the checks ran.
		await expect(
			steps.getByRole("rowheader", { name: /Write the feedback/u }),
		).not.toHaveTextContent("Skipped");
	},
});

/**
 * A run waited for something outside Hephaestus. One sentence names the longest wait from its
 * recorded times, and the name opens the step.
 */
export const LongestWait = meta.story({
	args: { state: ready(withWait(exampleReview())) },
	play: async ({ canvas, userEvent, args }) => {
		await expect(canvas.getByText(/^Longest wait:/u)).toHaveTextContent(
			/^Longest wait: Wait for the pipeline in Tests and failure paths, 1 min 35 s\.$/u,
		);
		await expect(canvas.queryByText(/First failure/u)).toBeNull();
		await userEvent.click(canvas.getByRole("button", { name: "Wait for the pipeline" }));
		await expect(args.onSelect).toHaveBeenCalledWith({
			kind: "step",
			run: "tests",
			id: "pipeline",
		});
	},
});

/** A person canceled the review. Results that were recorded before stay. */
export const Canceled = meta.story({
	args: { state: ready(exampleReview({ at: 128, state: "stopped" })) },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("button", { name: "Run again" })).toBeVisible();
		const checks = within(canvas.getByRole("table", { name: "Review checks" }));
		await expect(
			checks.getByRole("button", { name: "Handle missing values · Default · Not met" }),
		).toBeVisible();
	},
});

/** Run again starts with one press. Beside it, a reader can give the new review a question. */
export const RunAgainWithQuestion = meta.story({
	loaders: [questionFormLoader],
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

/** The request to cancel is sent, and the workflows end their current step. */
export const Canceling = meta.story({
	args: { state: ready(exampleReview({ at: 128, state: "stopping" })) },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("button", { name: "Canceling…" })).toBeVisible();
	},
});

/** The tool did not return one file. The practice that needs it has no outcome. */
export const PartialEvidence = meta.story({
	args: { state: ready(exampleReview({ partial: true })) },
	play: async ({ canvas }) => {
		const checks = within(canvas.getByRole("table", { name: "Review checks" }));
		await expect(
			checks.getByRole("button", {
				name: "Protect personal data · Default · Could not determine",
			}),
		).toBeVisible();
	},
});

/** The same review of a GitLab merge request, with GitLab's words for its versions. */
export const MergeRequest = meta.story({
	args: { state: ready(exampleReview({ tool: "gitlab" })) },
	play: async ({ canvas }) => {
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
		const checks = within(canvas.getByRole("table", { name: "Review checks" }));
		await userEvent.click(
			checks.getByRole("button", { name: "Handle missing values · Default · Not met" }),
		);
		await expect(canvas.getByRole("region", { name: "Details" })).toBeVisible();
		await expect(canvas.queryByRole("table", { name: "Review checks" })).toBeNull();
		await expectNoOverflowingElement();
	},
});
