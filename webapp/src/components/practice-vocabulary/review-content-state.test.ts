import { describe, expect, it } from "vite-plus/test";

import {
	localDateOfUtcDay,
	showsTimes,
	WITHHELD_CONTENT,
	withheldContentWords,
} from "./review-content-state";

describe("withheldContentWords", () => {
	it("says nothing for a review whose content shows", () => {
		expect(withheldContentWords("SHOWN")).toBeUndefined();
	});

	it("names each state that withholds the content", () => {
		expect(withheldContentWords("HIDDEN")).toBe(WITHHELD_CONTENT.HIDDEN);
		expect(withheldContentWords("UNAVAILABLE")).toBe(WITHHELD_CONTENT.UNAVAILABLE);
	});

	// A public operation's enum is open (ADR 0103 rule 3): a newer server may send a state this client does not know.
	it("reads a state it does not know as the line that claims no cause", () => {
		expect(withheldContentWords("RESTRICTED")).toBe(WITHHELD_CONTENT.HIDDEN);
	});
});

// ADR 0125 decision 14: a HIDDEN read carries each time as the start of its UTC day.
describe("showsTimes", () => {
	it("shows the times of a read that carries them, and a day for any other", () => {
		expect(showsTimes("SHOWN")).toBe(true);
		expect(showsTimes("UNAVAILABLE")).toBe(true);
		expect(showsTimes("HIDDEN")).toBe(false);
		expect(showsTimes("RESTRICTED")).toBe(false);
	});

	it("groups a UTC day under the same local date", () => {
		const local = localDateOfUtcDay(new Date("2026-11-20T00:00:00Z"));
		expect([local.getFullYear(), local.getMonth(), local.getDate()]).toStrictEqual([2026, 10, 20]);
	});
});
