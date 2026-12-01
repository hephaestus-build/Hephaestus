import { act, renderHook } from "@testing-library/react";
import { afterEach, describe, expect, it } from "vitest";

import {
	aiChoiceAllowsBrowserAssistant,
	setBrowserAssistantGrant,
	useBrowserAssistantGrant,
} from "./browser-grant";

afterEach(() => {
	window.localStorage.clear();
});

describe("useBrowserAssistantGrant", () => {
	it("is off by default and without an account", () => {
		expect(renderHook(() => useBrowserAssistantGrant("7")).result.current).toBe(false);
		expect(renderHook(() => useBrowserAssistantGrant(undefined)).result.current).toBe(false);
	});

	it("turns on and off in this tab at once", () => {
		const { result } = renderHook(() => useBrowserAssistantGrant("7"));
		act(() => setBrowserAssistantGrant("7", true));
		expect(result.current).toBe(true);
		act(() => setBrowserAssistantGrant("7", false));
		expect(result.current).toBe(false);
	});

	it("holds for one account only", () => {
		act(() => setBrowserAssistantGrant("7", true));
		expect(renderHook(() => useBrowserAssistantGrant("8")).result.current).toBe(false);
	});

	it("ends when another tab turns it off", () => {
		act(() => setBrowserAssistantGrant("7", true));
		const { result } = renderHook(() => useBrowserAssistantGrant("7"));
		expect(result.current).toBe(true);

		// Another tab removes the key; this tab hears of it only through the `storage` event.
		window.localStorage.removeItem("hephaestus:browser-assistant:7");
		act(() => {
			window.dispatchEvent(
				new StorageEvent("storage", { key: "hephaestus:browser-assistant:7", newValue: null }),
			);
		});
		expect(result.current).toBe(false);
	});
});

describe("aiChoiceAllowsBrowserAssistant", () => {
	it.each([
		["CLOUD", true],
		["IN_HOUSE_ONLY", true],
		["NO_AI", false],
		[null, false],
		[undefined, false],
	] as const)("%s allows it: %s", (choice, allowed) => {
		expect(aiChoiceAllowsBrowserAssistant(choice)).toBe(allowed);
	});
});
