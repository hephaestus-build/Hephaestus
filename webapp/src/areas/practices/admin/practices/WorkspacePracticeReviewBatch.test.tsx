import { cleanup, render, screen } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { afterEach, describe, expect, it, vi } from "vitest";

import type { ReviewBatch } from "@/api/types.gen";

import { reviewBatch } from "./review/fixtures";
import {
	WorkspacePracticeReviewBatch,
	type WorkspacePracticeReviewBatchProps,
} from "./WorkspacePracticeReviewBatch";

afterEach(cleanup);

function show(props: Partial<WorkspacePracticeReviewBatchProps> = {}) {
	const onChangeStatus = vi.fn<WorkspacePracticeReviewBatchProps["onChangeStatus"]>();
	render(
		<WorkspacePracticeReviewBatch
			batches={[]}
			totalBatches={0}
			load={{ status: "ready" }}
			onEstimate={vi.fn<WorkspacePracticeReviewBatchProps["onEstimate"]>()}
			onChangeStatus={onChangeStatus}
			{...props}
		/>,
	);
	return onChangeStatus;
}

const estimateButton = () => screen.getByRole("button", { name: "Estimate this review" });

describe("reviews of past work", () => {
	it("a failed first read offers a retry, claims no history and starts nothing", async () => {
		const onRetry = vi.fn<() => void>();
		show({ load: { status: "error", error: new Error("503"), pending: false, onRetry } });

		await userEvent.click(screen.getByRole("button", { name: "Retry" }));

		expect(onRetry).toHaveBeenCalledOnce();
		expect(estimateButton().hasAttribute("disabled")).toBe(true);
		expect(screen.queryByText("No past work reviewed yet")).toBeNull();
	});

	it("says nothing about past reviews while they load", () => {
		show({ load: { status: "loading" } });

		expect(estimateButton().hasAttribute("disabled")).toBe(true);
		expect(screen.queryByText("No past work reviewed yet")).toBeNull();
	});

	it("an estimate that matched no work can only be discarded", async () => {
		const batch = reviewBatch({ estimatedItems: 0, estimatedCostUsd: null });
		const onChangeStatus = show({ batches: [batch] });

		screen.getByText("Unknown");
		expect(screen.getByRole("button", { name: "Nothing to review" }).hasAttribute("disabled")).toBe(
			true,
		);
		await userEvent.click(screen.getByRole("button", { name: "Discard estimate" }));

		expect(onChangeStatus).toHaveBeenCalledWith(batch, "CANCELLED");
	});

	it.each<[NonNullable<ReviewBatch["pauseReason"]>, RegExp]>([
		["PAUSED_BY_ADMIN", /A workspace admin paused this review/u],
		["BUDGET_EXHAUSTED", /monthly AI budget/u],
		["REVIEW_MODEL_UNBOUND", /no review model that can run/u],
		["WORKSPACE_UNAVAILABLE", /Practice reviews are off/u],
	])("a review paused for %s says why and can be resumed", async (pauseReason, why) => {
		const batch = reviewBatch({ status: "PAUSED", pauseReason });
		const onChangeStatus = show({ batches: [batch] });

		screen.getByText(why);
		await userEvent.click(screen.getByRole("button", { name: "Resume" }));

		expect(onChangeStatus).toHaveBeenCalledWith(batch, "RUNNING");
	});

	it("a running review counts what it could not read and what it skipped, and can be stopped", async () => {
		const batch = reviewBatch({
			status: "RUNNING",
			submittedCount: 40,
			failedCount: 2,
			skippedCount: 3,
		});
		const onChangeStatus = show({ batches: [batch] });

		screen.getByText(/2 could not be read, so were not reviewed/u);
		screen.getByText("3 skipped. 3 with no recorded reason.");
		await userEvent.click(screen.getByRole("button", { name: "Pause" }));
		await userEvent.click(screen.getByRole("button", { name: "Stop this review" }));

		expect(onChangeStatus.mock.calls).toStrictEqual([
			[batch, "PAUSED"],
			[batch, "CANCELLED"],
		]);
	});

	it("the history separates a stopped review from a finished one and names what it leaves out", () => {
		show({
			batches: [
				reviewBatch({ status: "COMPLETED", submittedCount: 5, failedCount: 1, skippedCount: 2 }),
				reviewBatch({ id: "b", status: "CANCELLED", submittedCount: 1 }),
			],
			totalBatches: 3,
		});

		screen.getByText(/^Reviewed 5 code changes\. 1 could not be read/u);
		screen.getByText("Stopped after reviewing 1 code change.");
		screen.getByText("2 skipped. 2 with no recorded reason.");
		screen.getByText(/1 older review is not listed/u);
	});
});
