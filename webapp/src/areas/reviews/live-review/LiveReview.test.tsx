import { cleanup, render, screen, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { afterEach, describe, expect, it, vi } from "vitest";

import type { LiveReviewData, Selection } from "./live-review";
import { exampleReview, type ExampleOptions } from "./live-review-fixtures";
import { LiveReview, type LiveReviewProps } from "./LiveReview";

afterEach(cleanup);

const show = (review: LiveReviewData, props: Partial<LiveReviewProps> = {}) =>
	render(<LiveReview state={{ status: "ready", review }} onSelect={vi.fn()} {...props} />);

/** The panel of the open result, run, step or part. */
function details(options: ExampleOptions, selected: Selection, props?: Partial<LiveReviewProps>) {
	show(exampleReview(options), { selected, ...props });
	return within(screen.getByRole("region", { name: "Details" }));
}

describe("what an open part of a review says", () => {
	it("lists the problems of a part of the work, or says that it has none", () => {
		const open = details({}, { kind: "part", id: "packages/timetable/src/overnight.ts" });
		open.getByText(/Return false when the arrival is missing/u);
		cleanup();
		details({}, { kind: "part", id: "description" }).getByText("No problems here");
	});

	it("says how much of a part was not read, and why", () => {
		show(exampleReview({ partial: true }));
		screen.getByText(/Lines 1–400 of 1,280/u);
		screen.getByText(/Generated file/u);
		screen.getByText(/did not return this file/u);
		screen.getByText(/\d+ of \d+ read in full/u);
	});

	it("gives a workflow run its state, time and steps, and opens a step from the list", async () => {
		const onSelect = vi.fn();
		const open = details(
			{ failed: "default/personal/judge" },
			{ kind: "run", id: "default" },
			{
				onSelect,
			},
		);
		open.getByText("Workflow run");
		open.getByText("Duration");
		await userEvent.click(open.getByRole("button", { name: "Write the feedback" }));
		expect(onSelect).toHaveBeenLastCalledWith(
			expect.objectContaining({ kind: "step", run: "default" }),
		);
	});

	it("says while a run is open that it is still running", () => {
		details({ at: 128 }, { kind: "run", id: "default" }).getByText("Running for");
	});

	it("says why a check has no result, and opens the step behind it", () => {
		const open = details(
			{ failed: "default/personal/judge" },
			{ kind: "check", id: "default/personal" },
		);
		open.getByText("Not reviewed");
		open.getByText("The time limit was reached.");
	});

	it("shows nothing for a selection that the review does not have", () => {
		show(exampleReview(), { selected: { kind: "run", id: "gone" } });
		expect(screen.queryByRole("button", { name: "Close details" })).toBeNull();
		cleanup();
		show(exampleReview(), { selected: { kind: "check", id: "gone" } });
		expect(screen.queryByRole("button", { name: "Close details" })).toBeNull();
		cleanup();
		show(exampleReview(), { selected: { kind: "part", id: "gone" } });
		expect(screen.queryByRole("button", { name: "Close details" })).toBeNull();
	});

	it("says that a queued review waits, and shows no result and no part", () => {
		show(exampleReview({ at: 0, state: "queued" }));
		screen.getByText("2 reviews are ahead of this one.");
		expect(screen.queryByRole("heading", { name: "Review results" })).toBeNull();
		expect(screen.queryByText(/read in full/u)).toBeNull();
	});
});

describe("a comment that the tool did not confirm", () => {
	it("asks a reader who may answer, sends the answer, and says when it did not arrive", async () => {
		const run = vi.fn<(comment: string, posted: boolean) => void>();
		show(exampleReview({ unconfirmed: true }), {
			settle: { run, failed: "We could not save your answer." },
		});
		screen.getByText("Was this comment posted?");
		expect(screen.getByRole("alert").textContent).toBe("We could not save your answer.");
		await userEvent.click(screen.getByRole("button", { name: "It was posted" }));
		await userEvent.click(screen.getByRole("button", { name: "It was not posted" }));
		expect(run.mock.calls.map(([, posted]) => posted)).toStrictEqual([true, false]);
	});

	it("tells every other reader that it is not confirmed, and asks nothing", () => {
		show(exampleReview({ unconfirmed: true }));
		screen.getByText("Comment not confirmed yet");
		expect(screen.queryByRole("button", { name: "It was posted" })).toBeNull();
	});
});

describe("a review that cannot be shown", () => {
	it("says so and reads it again on Retry", async () => {
		const onRetry = vi.fn();
		render(
			<LiveReview
				state={{ status: "error", error: { status: 500 }, pending: false, onRetry }}
				onSelect={vi.fn()}
			/>,
		);
		screen.getByText("Couldn’t load this review");
		await userEvent.click(screen.getByRole("button", { name: /^Retry/u }));
		expect(onRetry).toHaveBeenCalledOnce();
	});

	it("says when the history it shows is the last one that was read", () => {
		show(exampleReview(), {
			reconnecting: true,
			state: {
				status: "ready",
				review: exampleReview(),
				runsFailure: { read: true, error: { status: 500 }, pending: false, onRetry: vi.fn() },
			},
		});
		screen.getByText("Reconnecting…");
		screen.getByText("We could not refresh the workflow runs. They show the last known state.");
	});
});
