import { expect, it } from "vitest";

import {
	parseActivityStack,
	parsePublicActivityStack,
	SELF_ACTIVITY_LEVEL_KINDS,
	WORKSPACE_ACTIVITY_LEVEL_KINDS,
} from "./activity-search";

it("keeps the person's category behind the item and stops at that item", () => {
	const detail = ["person:ada", "activity:reviews", "item:9007199254740993", "item:456"];
	expect(
		parseActivityStack(detail, WORKSPACE_ACTIVITY_LEVEL_KINDS).map(({ target }) => target),
	).toStrictEqual([
		{ kind: "person", login: "ada" },
		{ kind: "activity", category: "reviews", person: "ada" },
		{ kind: "item", itemId: "9007199254740993" },
	]);
	expect(parsePublicActivityStack(detail).map(({ kind }) => kind)).toStrictEqual([
		"person",
		"activity",
	]);
});

it("opens an item directly from the reader's timeline", () => {
	expect(
		parseActivityStack(["item:123"], SELF_ACTIVITY_LEVEL_KINDS).map(({ target }) => target),
	).toStrictEqual([{ kind: "item", itemId: "123" }]);
});

it.each(["", "work:123", "0", "12345678901234567890"])(
	"drops a malformed item ID %s and keeps the level behind it",
	(id) => {
		expect(
			parseActivityStack(["activity:reviews", `item:${id}`], SELF_ACTIVITY_LEVEL_KINDS).map(
				({ kind }) => kind,
			),
		).toStrictEqual(["activity"]);
	},
);
