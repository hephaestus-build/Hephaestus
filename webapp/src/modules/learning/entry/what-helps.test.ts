import { describe, expect, it } from "vitest";
import type { CatalogItem, LearningType, ManagedLearningEntry } from "@/api/types.gen";

import { entryByKey, managedEntries } from "./manage-examples";
import { canHelpWith, canTake, helpersOf, linkChoices } from "./what-helps";

const TYPES: LearningType[] = [
	"COMPETENCY",
	"LEARNING_OUTCOME",
	"ACTIVITY",
	"PRACTICE",
	"GUIDE",
	"EXAMPLE",
	"CASE",
];

describe("canHelpWith", () => {
	// The pairs that the server takes. It refuses every other one.
	it.each([
		["COMPETENCY", []],
		["LEARNING_OUTCOME", ["COMPETENCY"]],
		["ACTIVITY", ["COMPETENCY", "LEARNING_OUTCOME"]],
		["PRACTICE", ["COMPETENCY", "LEARNING_OUTCOME", "ACTIVITY"]],
		["GUIDE", ["COMPETENCY", "LEARNING_OUTCOME", "ACTIVITY", "PRACTICE"]],
		["EXAMPLE", ["COMPETENCY", "LEARNING_OUTCOME", "ACTIVITY", "PRACTICE"]],
		["CASE", ["COMPETENCY", "LEARNING_OUTCOME", "ACTIVITY", "PRACTICE"]],
	])("lets %s help only with a lower step", (helper, targets) => {
		expect(TYPES.filter((target) => canHelpWith(helper, target))).toStrictEqual(targets);
	});

	it("offers no link for a type that a newer server added", () => {
		expect(canHelpWith("VIDEO", "COMPETENCY")).toBe(false);
		expect(canHelpWith("GUIDE", "VIDEO")).toBe(false);
	});
});

describe("linkChoices", () => {
	it("keeps a link that this build would not offer, so that a save does not drop it", () => {
		const activity = entryByKey("split-your-next-change");
		const video: ManagedLearningEntry = {
			...entryByKey("stacked-changes"),
			key: "a-video",
			// @ts-expect-error A type that a newer server could send.
			type: "VIDEO",
		};
		const linked = { ...activity, helpedBy: [...activity.helpedBy, video] };
		expect(
			linkChoices(linked, "helpedBy", [...managedEntries, video]).map(({ key }) => key),
		).toContain("a-video");
		expect(
			linkChoices(activity, "helpedBy", [...managedEntries, video]).map(({ key }) => key),
		).not.toContain("a-video");
	});
});

const anItem: CatalogItem = {
	key: "an-item",
	kind: "RESOURCE",
	type: "GUIDE",
	name: "An item",
	taken: false,
	keyInUse: false,
	summary: "",
	icon: null,
	color: null,
	helpedBy: [],
};

function item(key: string, helpedBy: string[], rest: Partial<CatalogItem> = {}): CatalogItem {
	const ref = { ...anItem, ...rest, key };
	return { ...ref, helpedBy: helpedBy.map((other) => ({ ...ref, key: other })) };
}

describe("helpersOf", () => {
	it("finds what helps through every step, once, and past an entry whose key is in use", () => {
		const items = [
			item("top", ["middle", "both"], { taken: false }),
			item("middle", ["both", "deep"], { taken: false, keyInUse: true }),
			item("both", [], { taken: true }),
			item("deep", [], { taken: false }),
			item("other", [], { taken: false }),
		];
		expect(helpersOf("top", items).map(({ key }) => key)).toStrictEqual(["middle", "both", "deep"]);
		expect(
			helpersOf("top", items)
				.filter(canTake)
				.map(({ key }) => key),
		).toStrictEqual(["deep"]);
	});
});
