import { Folder, Rocket } from "lucide-react";
import { describe, expect, it } from "vitest";

import { getGroupVisual, groupInk, PILL, UNASSIGNED_GROUP_VISUAL } from "./group-visuals";

describe("groupVisuals", () => {
	it("draws a group with the icon and the color that an admin picked", () => {
		const visual = getGroupVisual("Rocket", "fuchsia");
		expect(visual.Icon).toBe(Rocket);
		expect(visual.pill).toBe(PILL.fuchsia);
	});

	it("uses a neutral fallback for missing or unknown values", () => {
		const visual = getGroupVisual("NotAnIcon", "chartreuse");
		expect(visual.Icon).toBe(Folder);
		expect(visual.pill).toBe(PILL.slate);
	});
});

describe("groupInk", () => {
	it("keeps every color's text and drops its ground, in both themes", () => {
		for (const pill of [...Object.values(PILL), UNASSIGNED_GROUP_VISUAL.pill]) {
			const ink = groupInk(pill).split(" ");
			expect(ink.some((name) => /(?:^|:)bg-/u.test(name))).toBe(false);
			expect(ink.filter((name) => /(?:^|:)text-/u.test(name))).toStrictEqual(
				pill.split(" ").filter((name) => /(?:^|:)text-/u.test(name)),
			);
		}
	});
});
