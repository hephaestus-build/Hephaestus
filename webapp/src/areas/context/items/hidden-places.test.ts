import { expect, it } from "vitest";

import { withoutHidden } from "./hidden-places";

it("leaves out a hidden team and every team in it", () => {
	const teams = [
		{ id: "1", name: "Platform", hidden: true },
		{ id: "2", name: "Build", parent: "1" },
		{ id: "3", name: "Release", parent: "2" },
		// Its parent is one that the reader cannot see.
		{ id: "4", name: "Design", parent: "9" },
	];
	expect(withoutHidden(teams, ({ parent }) => parent).map(({ name }) => name)).toStrictEqual([
		"Design",
	]);
});
