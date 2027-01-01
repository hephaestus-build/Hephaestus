import { describe, expect, it } from "vitest";

import { claimCurrentnessNote, currentnessCopy } from "./claim-currentness";

// A local wall-clock time, so the copy reads the same in every time zone.
const CAPTURED_AT = new Date(2026, 10, 3, 14, 5);

describe("currentnessCopy", () => {
	it("says nothing about a current check", () => {
		expect(
			currentnessCopy({
				currentness: "CURRENT",
				unverifiableReason: null,
				capturedAt: CAPTURED_AT,
			}),
		).toBeUndefined();
	});

	it("says that the record is missing, with no time, when the record is missing", () => {
		const copy = currentnessCopy({
			currentness: "UNVERIFIABLE",
			unverifiableReason: "RECORD_MISSING",
			capturedAt: null,
		});

		expect(copy?.badge).toBe("Unverified check");
		expect(copy?.note).toBe("We cannot verify what this Check was based on.");
		expect(copy?.description).toMatch(/^The record of what this Check was based on is missing/u);
	});

	it("says that the work could not be read, and the time of the work it is based on, when the work is unreadable", () => {
		const copy = currentnessCopy({
			currentness: "UNVERIFIABLE",
			unverifiableReason: "WORK_UNREADABLE",
			capturedAt: CAPTURED_AT,
		});

		expect(copy?.badge).toBe("Cannot verify now");
		expect(copy?.note).toBe(
			"We could not read the latest version of the work. It is based on the work as of 3 November 2026, 2:05 pm.",
		);
		expect(copy?.description).toContain(
			"We can show this Check as current once we verify it against the latest version.",
		);
		expect(copy?.description).not.toContain("missing");
	});

	it("omits the time when an unreadable check has none", () => {
		expect(
			claimCurrentnessNote({
				currentness: "UNVERIFIABLE",
				unverifiableReason: "WORK_UNREADABLE",
				capturedAt: null,
			}),
		).toBe("We could not read the latest version of the work.");
	});

	it("claims no reason when an unverifiable check names none", () => {
		expect(
			claimCurrentnessNote({
				currentness: "UNVERIFIABLE",
				unverifiableReason: null,
				capturedAt: null,
			}),
		).toBe("We cannot tell whether this Check still describes the work.");
	});
});
