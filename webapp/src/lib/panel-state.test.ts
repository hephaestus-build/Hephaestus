import { describe, expect, it, vi } from "vitest";

import {
	combineReadFailures,
	combinePanelStates,
	type LoadState,
	queryLoadState,
} from "./panel-state";

function retryFailedRead(state: LoadState) {
	if (state.status === "error") {
		state.onRetry();
	}
}

describe("Retry in a panel", () => {
	it("is pending while a failed read is paused", () => {
		const refetch = vi.fn();
		const error = new Error("The service is starting.");
		const state = queryLoadState({
			isPending: false,
			isError: true,
			error,
			fetchStatus: "paused",
			refetch,
		});

		expect(state).toMatchObject({ status: "error", error, pending: true });
		retryFailedRead(state);
		expect(refetch).not.toHaveBeenCalled();
	});

	it("retries each failed read once without canceling a read already in flight", () => {
		const first = vi.fn();
		const second = vi.fn();
		const successful = vi.fn();
		const failed = { isPending: false, isError: true, error: { status: 503 } };
		const failure = combineReadFailures([
			{ ...failed, refetch: first },
			{ ...failed, refetch: second },
			{ isPending: false, isError: false, error: null, refetch: successful },
		]);
		failure?.onRetry();
		expect(first).toHaveBeenCalledExactlyOnceWith({ cancelRefetch: false });
		expect(second).toHaveBeenCalledExactlyOnceWith({ cancelRefetch: false });
		expect(successful).not.toHaveBeenCalled();
	});

	it("stays pending while any of its failed reads runs", () => {
		const onRetry = vi.fn();
		const error = new Error("The service is starting.");
		const state = combinePanelStates([
			{ status: "error", pending: false, error, onRetry },
			{ status: "error", error: new Error("The service is busy."), onRetry, pending: true },
		]);

		expect(state).toMatchObject({ status: "error", error, pending: true });
		retryFailedRead(state);
		expect(onRetry).not.toHaveBeenCalled();
	});
});
