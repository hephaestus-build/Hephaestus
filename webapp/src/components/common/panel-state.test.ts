import { describe, expect, it, vi } from "vitest";

import { combinePanelStates, type LoadState, queryLoadState } from "./panel-state";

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
