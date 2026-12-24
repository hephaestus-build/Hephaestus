import { act, renderHook } from "@testing-library/react";
import { expect, it, vi } from "vitest";

import { DEFAULT_TRACE_DISPLAY, useTraceDisplay } from "./trace-display";

const blocked = () => {
	throw new Error("Storage is blocked");
};

it("shows the default, and keeps a choice while the page is open, where storage is unavailable", () => {
	const reads = vi.spyOn(Storage.prototype, "getItem").mockImplementation(blocked);
	const writes = vi.spyOn(Storage.prototype, "setItem").mockImplementation(blocked);
	try {
		const { result, unmount } = renderHook(() => useTraceDisplay());
		expect(result.current[0]).toStrictEqual(DEFAULT_TRACE_DISPLAY);
		const chosen = { ...DEFAULT_TRACE_DISPLAY, connections: true };
		act(() => result.current[1](chosen));
		expect(result.current[0]).toStrictEqual(chosen);
		unmount();
	} finally {
		reads.mockRestore();
		writes.mockRestore();
	}
});
