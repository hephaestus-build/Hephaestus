import { describe, expect, it } from "vitest";

import { checkOutcomeDef } from "./outcome-defs";
import { resultSeverity } from "./severity-defs";

describe("check severity", () => {
	it.each(["MET", "DOES_NOT_APPLY", "COULD_NOT_DETERMINE"] as const)(
		"does not show severity for %s",
		(outcome) => {
			expect(resultSeverity({ outcome, severity: "CRITICAL" })).toBeUndefined();
		},
	);
	it("shows the severity of a not-met check", () => {
		expect(resultSeverity({ outcome: "NOT_MET", severity: "CRITICAL" })?.label).toBe("Critical");
	});
});

describe("check outcome", () => {
	it("counts the problems of a not met check", () => {
		expect(checkOutcomeDef("NOT_MET", 3)).toMatchObject({
			label: "Not met · 3 problems",
			badgeVariant: "warning",
		});
		expect(checkOutcomeDef("NOT_MET", 1).label).toBe("Not met · 1 problem");
	});
	it("says the outcome alone where no problem is counted", () => {
		expect(checkOutcomeDef("NOT_MET", undefined).label).toBe("Not met");
		expect(checkOutcomeDef("COULD_NOT_DETERMINE", 0).label).toBe("Could not determine");
	});
});
