import { act, renderHook } from "@testing-library/react";
import { describe, expect, it, vi } from "vitest";

import { deferred } from "@/test/async";

import { combineReadFailures } from "@/lib/panel-state";
import { useRetryView } from "./use-retry-view";

describe("useRetryView", () => {
	it("holds the view and error until every read settles", async () => {
		const first = deferred();
		const second = deferred();
		const error = new Error("The service is starting.");
		const firstRead = vi.fn(async () => first.promise);
		const secondRead = vi.fn(async () => second.promise);
		const readFailure = combineReadFailures([
			{ isError: true, isPending: false, error, refetch: firstRead },
			{ isError: true, isPending: false, error, refetch: secondRead },
		]);
		const { result, rerender } = renderHook(
			({ view, failure }) => useRetryView("report", view, failure),
			{ initialProps: { view: "error", failure: readFailure } },
		);

		act(() => result.current.failure?.onRetry());
		await act(async () => first.reject(new Error("Access denied")));
		rerender({ view: "ready", failure: undefined });
		expect(result.current.view).toBe("error");
		expect(result.current.failure?.error).toBe(error);
		expect(result.current.failure?.pending).toBe(true);

		act(() => result.current.failure?.onRetry());
		expect(firstRead).toHaveBeenCalledExactlyOnceWith({ cancelRefetch: false });
		expect(secondRead).toHaveBeenCalledExactlyOnceWith({ cancelRefetch: false });
		await act(async () => second.resolve());
		expect(result.current).toStrictEqual({ view: "ready", failure: undefined });
	});
});
