import { describe, expect, it } from "vitest";
import { itemKindLabel, itemKindNoun, workKindFilter, workKindChoices } from "./item-kinds";
import type { WorkOption } from "./work-options";

const options = [
	{
		kind: "tracker.ticket",
		key: "gitlab.ticket",
		statuses: [],
		provider: "GITLAB",
		group: "Tickets",
		name: { one: "ticket", many: "tickets" },
		part: { one: "entry", many: "entries" },
		events: [],
		roles: [],
		peopleRoles: [],
		onWork: [],
	},
] satisfies WorkOption[];

describe("work options", () => {
	it("uses the provider's words without guessing another provider", () => {
		expect(itemKindLabel("tracker.ticket", 2, options)).toBe("Tickets");
		expect(itemKindNoun("tracker.ticket", 1)).toBe("piece of work");
	});
	it("keeps an obsolete filter until it is cleared", () => {
		expect(workKindFilter.parse("old.chapter")).toBe("old.chapter");
		expect(workKindChoices(options, "old.chapter")).toStrictEqual([
			"tracker.ticket",
			"old.chapter",
		]);
		expect(workKindChoices(options, undefined)).toStrictEqual(["tracker.ticket"]);
		for (const invalid of [null, 123, "a.", "a.b.c", `a.${"b".repeat(63)}`]) {
			expect(workKindFilter.parse(invalid)).toBeUndefined();
		}
	});
});
