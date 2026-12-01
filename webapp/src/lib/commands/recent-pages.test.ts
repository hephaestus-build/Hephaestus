import { act, renderHook } from "@testing-library/react";
import { afterEach, describe, expect, it, vi } from "vitest";

import { recordRecentPage, useRecentPageIds } from "./recent-pages";

afterEach(() => {
	window.localStorage.clear();
	vi.restoreAllMocks();
});

describe("recent pages", () => {
	it("keeps the last five, newest first, each once", () => {
		const { result } = renderHook(() => useRecentPageIds("7"));
		act(() => {
			for (const id of ["a", "b", "c", "d", "e", "b", "f"]) {
				recordRecentPage("7", id);
			}
		});
		expect(result.current).toStrictEqual(["f", "b", "e", "d", "c"]);
	});

	it("belongs to one account", () => {
		act(() => recordRecentPage("7", "activity"));
		expect(renderHook(() => useRecentPageIds("8")).result.current).toStrictEqual([]);
		expect(renderHook(() => useRecentPageIds(undefined)).result.current).toStrictEqual([]);
	});

	it("reads text it did not write as none", () => {
		window.localStorage.setItem("hephaestus:recent-pages:7", "{not json");
		expect(renderHook(() => useRecentPageIds("7")).result.current).toStrictEqual([]);
		window.localStorage.setItem("hephaestus:recent-pages:7", JSON.stringify([1, 2]));
		expect(renderHook(() => useRecentPageIds("7")).result.current).toStrictEqual([]);
	});

	it("shows none, and throws nothing, where the browser refuses storage", () => {
		vi.spyOn(Storage.prototype, "getItem").mockImplementation(() => {
			throw new DOMException("denied", "SecurityError");
		});
		vi.spyOn(Storage.prototype, "setItem").mockImplementation(() => {
			throw new DOMException("denied", "SecurityError");
		});
		const { result } = renderHook(() => useRecentPageIds("7"));
		expect(() => act(() => recordRecentPage("7", "activity"))).not.toThrow();
		expect(result.current).toStrictEqual([]);
	});
});
