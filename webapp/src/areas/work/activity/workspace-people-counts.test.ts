import { expect, it } from "vitest";
import type { Person } from "@/api/types.gen";
import type { WorkCounts } from "@/areas/work/work-reads";
import { sam, pull } from "@/integrations/items/token-examples";
import { workspacePeopleFromCounts } from "./workspace-people-counts";

const asOf = new Date("2026-12-30T12:00:00Z");
const before = new Date("2026-12-20T12:00:00Z");
const accounts = [
	{ key: "one", automated: false, places: [], reference: sam },
	{ key: "two", automated: false, places: [], reference: { ...sam, origin: pull.origin } },
];
const people: Person[] = [
	{ key: "member.17", name: "Sam", accounts },
	{
		key: "other",
		name: "Sam",
		accounts: [{ key: "three", reference: sam, automated: false, places: [] }],
	},
	{
		key: "bot",
		name: "Sam",
		accounts: [{ key: "bot", reference: sam, automated: true, places: [] }],
	},
];
function read(tool: string, keys: string[]): WorkCounts {
	return {
		asOf,
		total: { count: keys.length, query: "" },
		groups: keys.map((person) => ({
			by: { person, tool },
			count: { count: 1, query: `person=${person}&tool=${tool}` },
			latest: person === "other" ? asOf : before,
		})),
	};
}
it("uses the directory key for linked accounts and never adds up tools or matches names", () => {
	const requests = read(pull.origin.provider, ["member.17", "absent"]);
	const reviews = read(sam.origin.provider, ["member.17", "other", "bot"]);
	const state = workspacePeopleFromCounts(people, {
		"pull-requests": requests,
		reviews,
		issues: read(sam.origin.provider, []),
	});
	expect(state.people.map((row) => row.key)).toStrictEqual(["other", "member.17"]);
	expect(state.automation.map((row) => row.key)).toStrictEqual(["bot"]);
	const row = state.people[1];
	expect(row?.counts.get(pull.origin.provider)?.["pull-requests"]).toBe(requests.groups[0]?.count);
	expect(row?.counts.get(sam.origin.provider)?.reviews).toBe(reviews.groups[0]?.count);
	expect(row?.counts.get(sam.origin.provider)?.issues).toBeUndefined();
});
