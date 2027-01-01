import { describe, expect, it, vi } from "vitest";
import { reviewReading } from "./review-reading";

describe("Reviews on the selected connection", () => {
	const state = { status: "ready" } as const;
	const ready = { state: "reading", acting: true };
	const other = { ...ready, acting: false };
	const importing = { ...ready, state: "importing" };
	it("requires an acting copy that is ready to read", () => {
		expect(reviewReading({ state, entries: [other, ready] })).toBe("ready");
		expect(reviewReading({ state, entries: [other, importing] })).toBe("waiting");
		expect(reviewReading({ state, entries: [other] })).toBe("unavailable");
		expect(reviewReading({ state, entries: [{ state: "reading" }] })).toBe("unavailable");
		expect(reviewReading({ state, entries: [] })).toBe("empty");
	});
	it("checks collections without applying repository ownership rules", () => {
		expect(reviewReading({ state, collections: [] })).toBe("empty");
		expect(reviewReading({ state, collections: [{ state: "reading" }] })).toBe("ready");
		expect(reviewReading({ state, collections: [{ state: "importing" }] })).toBe("waiting");
		expect(reviewReading({ state, collections: [{ state: "paused" }] })).toBe("unavailable");
	});
	it.each(["paused", "failed", "archived", "not_found", undefined])(
		"does not announce a %s copy as ready",
		(value) => {
			expect(reviewReading({ state, entries: [{ state: value, acting: true }] })).toBe(
				"unavailable",
			);
		},
	);
	it("requires a fresh list before reporting that work can be read", () => {
		const failure = { error: new Error("offline"), pending: false, onRetry: vi.fn() };
		expect(reviewReading({ state: { status: "loading" }, entries: [] })).toBe("loading");
		expect(reviewReading({ state: { status: "error", ...failure }, entries: [] })).toBe(
			"unavailable",
		);
		expect(reviewReading({ state: { ...state, refreshFailure: failure }, entries: [ready] })).toBe(
			"unavailable",
		);
	});
});
