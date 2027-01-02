import { describe, expect, it } from "vitest";

import { workSearchSchema } from "@/modules/context/queries/activity/activity-search";
import { groupLink, groupOf, groupsOf, queryOf, toolSearch, typeSearch } from "./work-pages";

const yours = workSearchSchema.parse({ view: "yours", range: "30d" });
const workspace = workSearchSchema.parse({ view: "workspace" });
describe("the keys of the table in the address of Work", () => {
	it("are absent in an address without them", () => {
		const { by, tool, type, status, place, person } = workSearchSchema.parse({
			view: "workspace",
		});
		expect([by, tool, type, status, place, person]).toStrictEqual(Array.from({ length: 6 }));
	});

	it("read a group and one choice of each filter", () => {
		expect(
			workSearchSchema.parse({
				by: "week",
				tool: "github",
				type: "gitlab.merge_request",
				status: "open",
				place: "org:17",
				person: "member.7",
			}),
		).toMatchObject({
			by: "week",
			tool: ["github"],
			type: ["gitlab.merge_request"],
			status: ["open"],
			place: ["org:17"],
			person: ["member.7"],
		});
	});

	it("read a repeated key as several choices, each once", () => {
		const { type } = workSearchSchema.parse({
			type: ["github.pull_request", "gitlab.merge_request", "github.pull_request"],
		});
		expect(type).toStrictEqual(["github.pull_request", "gitlab.merge_request"]);
	});

	it("read an id of a tool also when the router made a number of it", () => {
		expect(workSearchSchema.parse({ repository: 19, project: ["7", 8] })).toMatchObject({
			repository: ["19"],
			project: ["7", "8"],
		});
		expect(workSearchSchema.parse({}).repository).toBeUndefined();
	});

	it("keep the choices that are keys when others are empty or too long", () => {
		expect(workSearchSchema.parse({ place: ["", "org:17", "p".repeat(129)] }).place).toStrictEqual([
			"org:17",
		]);
		expect(
			workSearchSchema.parse({ type: Array.from({ length: 40 }, (_unused, index) => `t${index}`) })
				.type,
		).toHaveLength(32);
	});

	it.each([
		["an unknown group", { by: "team" }, "by"],
		["a group by place, which the table had before", { by: "place" }, "by"],
		["an empty type", { type: "" }, "type"],
		["a place that is too long", { place: "p".repeat(129) }, "place"],
		["a person that is no text", { person: { key: "member.7" } }, "person"],
		["a status that is a number", { status: 7 }, "status"],
	] as const)("drop %s and keep the rest of the address", (_name, raw, key) => {
		const parsed = workSearchSchema.parse({ ...raw, view: "workspace" });
		expect(parsed[key]).toBeUndefined();
		expect(parsed).toMatchObject({ view: "workspace" });
	});
});

describe("the group of the table", () => {
	const one = { type: ["github.pull_request"] };

	it("is the type, and the week for the activity of one type", () => {
		expect(groupOf({})).toBe("type");
		expect(groupOf(one)).toBe("week");
		expect(groupOf({ type: ["github.pull_request", "github.issue"] })).toBe("type");
		// The activity of a period has no status and no role.
		expect(groupOf({ ...one, status: ["open"] })).toBe("type");
		expect(groupOf({ ...one, role: "reviewed" })).toBe("type");
	});

	it("can be the status of one type, unless one status is chosen", () => {
		expect(groupsOf(one)).toStrictEqual(["week", "type", "status"]);
		expect(groupsOf({ ...one, status: ["open", "draft"] })).toStrictEqual(["type", "status"]);
		expect(groupsOf({ ...one, status: ["open"] })).toStrictEqual(["type"]);
		expect(groupOf({ by: "status" })).toBe("type");
	});

	it("can be the person on the work of everyone, and never first", () => {
		const everyone = { view: "workspace" } as const;
		expect(groupsOf(everyone)).toStrictEqual(["type", "person"]);
		expect(groupsOf({ ...everyone, ...one }).at(-1)).toBe("person");
		// The server refuses a count by person of the work of one person.
		expect(groupsOf({ ...everyone, person: ["member.7"] })).toStrictEqual(["type"]);
		expect(groupOf({ view: "yours", by: "person" })).toBe("type");
	});

	it("is the one that the address names when its filters offer it", () => {
		expect(groupOf({ ...one, by: "type" })).toBe("type");
		expect(groupOf({ by: "week" })).toBe("type");
	});
});

describe("the query of an address", () => {
	it("is its filters, with the days of the page", () => {
		const search = workSearchSchema.parse({
			view: "workspace",
			by: "week",
			type: "gitlab.merge_request",
			status: ["open", "merged"],
			from: "2026-03-01",
			to: "2026-03-31",
			detail: ["item:9012"],
		});
		expect(queryOf(search)).toStrictEqual({
			type: ["gitlab.merge_request"],
			status: ["open", "merged"],
			from: "2026-03-01",
			to: "2026-03-31",
		});
	});

	it("names a person only on the view of everyone, and a role only with a person", () => {
		const about = workSearchSchema.parse({ person: "member.7", role: "author" });
		expect(queryOf({ ...about, view: "workspace" })).toStrictEqual({
			person: ["member.7"],
			role: "author",
		});
		expect(queryOf({ ...workspace, role: "author" })).toStrictEqual({});
		expect(queryOf({ ...about, view: "yours" })).toStrictEqual({ role: "author" });
	});

	it("names a repository and a team only under GitHub, and a project and a group only under GitLab", () => {
		const narrowed = workSearchSchema.parse({
			repository: "19",
			team: "3",
			project: ["7", "8"],
			group: "5",
		});
		const under = (...tool: string[]) => queryOf({ ...narrowed, tool });
		expect(under("github")).toStrictEqual({
			tool: ["github"],
			repository: ["19"],
			team: ["3"],
		});
		expect(under("gitlab")).toStrictEqual({
			tool: ["gitlab"],
			project: ["7", "8"],
			group: ["5"],
		});
		expect(under("github", "gitlab")).toStrictEqual({ tool: ["github", "gitlab"] });
		expect(queryOf(narrowed)).toStrictEqual({});
	});

	it("is empty for an address without filters", () => {
		expect(queryOf(yours)).toStrictEqual({});
	});
});

describe("the choice of a tool", () => {
	it("keeps the type and its status only under the tool of the type", () => {
		const chosen = { type: ["github.issue"], status: ["open"] };
		expect(toolSearch(chosen, "github")).toMatchObject({ tool: ["github"], ...chosen });
		expect(toolSearch(chosen)).toMatchObject({ tool: undefined, ...chosen });
		expect(toolSearch(chosen, "gitlab")).toMatchObject({
			tool: ["gitlab"],
			type: undefined,
			status: undefined,
		});
	});

	it("keeps a role only under the tool of its type", () => {
		const chosen = workSearchSchema.parse({ type: "github.issue", role: "assignee" });
		expect(toolSearch(chosen, "github").role).toBe("assignee");
		expect(toolSearch(chosen, "slack").role).toBeUndefined();
	});

	it("clears the filters of the last tool and closes its levels", () => {
		const outline = workSearchSchema.parse({
			collection: "3",
			channel: "5",
			answered: false,
			place: "org:17",
			repository: "19",
			team: "3",
			project: "7",
			group: "5",
			detail: ["item:1"],
		});
		expect({ ...outline, ...toolSearch(outline, "github") }).toMatchObject({
			collection: undefined,
			unresolved: undefined,
			quietSince: undefined,
			channel: undefined,
			answered: undefined,
			place: undefined,
			repository: undefined,
			team: undefined,
			project: undefined,
			group: undefined,
			detail: undefined,
		});
	});
});

it("a choice of a type leaves the statuses and the group of the last one behind", () => {
	expect(typeSearch("github.issue")).toStrictEqual({
		type: ["github.issue"],
		status: undefined,
		by: undefined,
	});
	expect(typeSearch().type).toBeUndefined();
});

describe("the links of the Work page", () => {
	it("name a group, and leave the first group of the filters out of the address", () => {
		const one = { ...yours, type: ["github.pull_request"] };
		expect(groupLink("acme", one, "type").search.by).toBe("type");
		expect(groupLink("acme", { ...one, by: "type" }, "week").search.by).toBeUndefined();
		expect(groupLink("acme", { ...workspace, by: "week" }, "type").search.by).toBeUndefined();
	});
});
