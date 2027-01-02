import { describe, expect, it } from "vitest";

import { problemType } from "@/lib/problem-detail";
import { mockAdmin } from "@/mocks/fixtures/practice";

import { entryConflictOf } from "./entry-conflict";

const changed = { type: problemType("changed-since-shown"), status: 409, title: "Conflict" };

describe("entryConflictOf", () => {
	it("says who saved the draft, and when", () => {
		expect(
			entryConflictOf({
				...changed,
				reason: "CHANGED",
				updatedBy: mockAdmin,
				updatedAt: "2027-01-02T10:00:00Z",
			}),
		).toStrictEqual({
			reason: "CHANGED",
			updatedBy: mockAdmin,
			updatedAt: new Date("2027-01-02T10:00:00Z"),
		});
	});

	it("keeps the reason when the server names nobody and no time", () => {
		expect(entryConflictOf({ ...changed, reason: "GONE", updatedBy: null })).toStrictEqual({
			reason: "GONE",
			updatedBy: null,
			updatedAt: null,
		});
	});

	it("reads a conflict without a reason as another version in use", () => {
		expect(entryConflictOf(changed)).toStrictEqual({ reason: "OTHER_VERSION" });
	});

	it("leaves every other refusal to the caller", () => {
		expect(entryConflictOf({ status: 400, title: "Invalid request", reason: "GONE" })).toBeNull();
	});
});
