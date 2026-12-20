import { render, screen } from "@testing-library/react";
import { expect, it } from "vitest";

import {
	UNKNOWN_ACTIVITY_KIND_DEF,
	ACTIVITY_KIND_DEFS,
} from "@/areas/work/activity/activity-kind-defs";
import { OUTCOME_DEFS } from "@/components/practice-vocabulary/outcome-defs";
import { definitionFor, UNKNOWN_STATUS_DEF } from "./status-def";
import { StatusBadge } from "./StatusBadge";

it("keeps a known value's words and renders a neutral unknown for a new server value", () => {
	expect(definitionFor(OUTCOME_DEFS, "MET").label).toBe("Met");
	render(<StatusBadge def={definitionFor(OUTCOME_DEFS, "FUTURE_OUTCOME")} />);
	screen.getByText("Unknown");
	expect(screen.queryByText("FUTURE_OUTCOME")).toBeNull();
});

it.each(["constructor", "toString", "__proto__"])(
	"does not interpret %s as a known definition",
	(value) => {
		expect(definitionFor(OUTCOME_DEFS, value)).toBe(UNKNOWN_STATUS_DEF);
	},
);

/** A registry whose entries carry fields that `StatusDef` does not have. */
const PURPOSE_DEFS = { REVIEW: { title: "Practice reviews", short: "Review" } };
const UNKNOWN_PURPOSE_DEF = { title: "Unknown purpose", short: "Unknown" };

it("retains the typed fields that rich registries need for an unknown value", () => {
	const purpose = definitionFor(PURPOSE_DEFS, "NEW_PURPOSE", UNKNOWN_PURPOSE_DEF);
	expect(purpose.title).toBe("Unknown purpose");
	expect(definitionFor(PURPOSE_DEFS, "REVIEW", UNKNOWN_PURPOSE_DEF).short).toBe("Review");
	const activity = definitionFor(ACTIVITY_KIND_DEFS, "NEW_ACTIVITY", UNKNOWN_ACTIVITY_KIND_DEF);
	expect(activity.noun("GITHUB")).toStrictEqual({
		one: "unknown activity",
		many: "unknown activities",
	});
});

it("supports registries of explanatory text with the same unknown-value policy", () => {
	expect(definitionFor({ KNOWN: "Known reason" }, "NEW_REASON", "Unknown reason")).toBe(
		"Unknown reason",
	);
});
