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
});
