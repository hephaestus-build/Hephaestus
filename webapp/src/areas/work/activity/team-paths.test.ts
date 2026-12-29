import { describe, expect, it } from "vitest";

import { exampleReference } from "@/stories/integrations/test-data";
import { teamPaths } from "./team-paths";

describe("teamPaths", () => {
	it("names a sub-team by its path, in path order", () => {
		expect(
			teamPaths([
				{
					id: 2,
					key: "payments",
					reference: exampleReference({
						provider: "GITHUB",
						kind: "team",
						id: "2",
						title: "Payments",
					}),
					parentId: 1,
				},
				{
					id: 1,
					key: "platform",
					reference: exampleReference({
						provider: "GITHUB",
						kind: "team",
						id: "1",
						title: "Platform",
					}),
				},
				{
					id: 3,
					key: "orphan",
					reference: exampleReference({
						provider: "GITHUB",
						kind: "team",
						id: "3",
						title: "Orphan",
					}),
					parentId: 9,
				},
			]).map(({ key, label }) => ({ key, label })),
		).toStrictEqual([
			{ key: "orphan", label: "Orphan" },
			{ key: "platform", label: "Platform" },
			{ key: "payments", label: "Platform / Payments" },
		]);
	});

	it("never infers a parent from a different source or exposes a withheld or ambiguous option", () => {
		expect(
			teamPaths([
				team(1, "platform", "one.example"),
				team(2, "platform", "two.example"),
				team(3, "web", "two.example"),
				{ id: 4, key: "private", reference: { availability: "UNAVAILABLE" } },
			]).map(({ key, label }) => ({ key, label })),
		).toStrictEqual([{ key: "web", label: "web" }]);
	});
});

function team(id: number, key: string, host: string) {
	return {
		id,
		key,
		parentId: 1,
		reference: exampleReference({
			provider: "GITLAB",
			host,
			kind: "team",
			id: String(id),
			title: key,
		}),
	};
}
