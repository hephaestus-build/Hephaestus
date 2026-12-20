import { describe, expect, it } from "vitest";

import { isolated } from "./isolate-text";

describe("isolated", () => {
	it("wraps plain text in one first-strong isolate", () => {
		expect(isolated("Journey map")).toBe("\u2068Journey map\u2069");
	});

	it("drops an end mark that closes nothing, so an override after it stays inside", () => {
		expect(isolated("x\u2069\u202ERetro board")).toBe("\u2068x\u202ERetro board\u2069");
	});

	it("closes an isolate that the text leaves open", () => {
		expect(isolated("x\u2067Retro board")).toBe("\u2068x\u2067Retro board\u2069\u2069");
	});

	it("keeps an isolate that the text opens and closes itself", () => {
		expect(isolated("a\u2066b\u2069c\u2069")).toBe("\u2068a\u2066b\u2069c\u2069");
	});

	it.each([
		["line feed", "\n"],
		["carriage return", "\r"],
		["file separator", "\u001C"],
		["group separator", "\u001D"],
		["record separator", "\u001E"],
		["next line", "\u0085"],
		["paragraph separator", "\u2029"],
	])("turns a %s, which would end the isolate, into a space", (_name, paragraphBreak) => {
		expect(isolated(`x${paragraphBreak}\u202ERetro board`)).toBe("\u2068x \u202ERetro board\u2069");
	});

	it.each([
		["tab", "\t"],
		["line tabulation", "\u000B"],
		["unit separator", "\u001F"],
	])("turns a %s, which takes the paragraph's direction, into a space", (_name, segmentBreak) => {
		expect(isolated(`x${segmentBreak}\u202ERetro board`)).toBe("\u2068x \u202ERetro board\u2069");
	});
});
