import { describe, expect, it } from "vitest";

import { workSearchSchema } from "./activity/activity-search";
import { filtersOf, filterText } from "./work-address";
import {
	filterLink,
	groupLink,
	groupOf,
	groupsOf,
	listDrawerLink,
	personWorkLink,
	queryOf,
	typeLink,
} from "./work-pages";

const yours = workSearchSchema.parse({ view: "yours", range: "30d" });
const workspace = workSearchSchema.parse({ view: "workspace", team: "core" });
describe("the keys of the table in the address of Work", () => {
	it("are absent in an address without them", () => {
		const { by, connection, type, status, place, person } = workSearchSchema.parse({
			view: "workspace",
		});
		expect([by, connection, type, status, place, person]).toStrictEqual(Array.from({ length: 6 }));
	});

	it("read a group and one choice of each filter", () => {
		expect(
			workSearchSchema.parse({
				by: "place",
				connection: "github/cloud",
				type: "gitlab.merge_request",
				status: "open",
				place: "org:17",
				person: "member.7",
			}),
		).toMatchObject({
			by: "place",
			connection: ["github/cloud"],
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
		["a group by a name of the reads before", { by: "kind" }, "by"],
		["an empty type", { type: "" }, "type"],
		["a place that is too long", { place: "p".repeat(129) }, "place"],
		["a person that is no text", { person: { key: "member.7" } }, "person"],
		["a status that is a number", { status: 7 }, "status"],
	] as const)("drop %s and keep the rest of the address", (_name, raw, key) => {
		const parsed = workSearchSchema.parse({ ...raw, view: "workspace", team: "core" });
		expect(parsed[key]).toBeUndefined();
		expect(parsed).toMatchObject({ view: "workspace", team: "core" });
	});
});

describe("the group of the table", () => {
	it("is the type for your own work and the person for the workspace's", () => {
		expect(groupOf({ view: "yours" })).toBe("type");
		expect(groupOf({ view: "workspace" })).toBe("person");
		expect(groupOf({})).toBe("type");
	});

	it("is the one that the address names when the view offers it", () => {
		expect(groupOf({ view: "workspace", by: "place" })).toBe("place");
		expect(groupOf({ view: "yours", by: "place" })).toBe("place");
	});

	it("is never the person for your own work", () => {
		expect(groupsOf("yours")).not.toContain("person");
		expect(groupOf({ view: "yours", by: "person" })).toBe("type");
	});
});

describe("the query of an address", () => {
	it("is its filters, with the team and the days of the page", () => {
		const search = workSearchSchema.parse({
			view: "workspace",
			by: "place",
			team: "core",
			type: "gitlab.merge_request",
			status: ["open", "merged"],
			from: "2026-03-01",
			to: "2026-03-31",
			detail: ["item:9012"],
		});
		expect(queryOf(search)).toStrictEqual({
			type: ["gitlab.merge_request"],
			status: ["open", "merged"],
			team: ["core"],
			from: "2026-03-01",
			to: "2026-03-31",
		});
	});

	it("is empty for an address without filters", () => {
		expect(queryOf(yours)).toStrictEqual({});
	});
});

describe("the drawer that lists the work of a query", () => {
	const filters = { type: ["gitlab.merge_request"], place: ["org:17", "group 9/web"] };

	it("has the text of the query as its id, over what is open", () => {
		const open = workSearchSchema.parse({ view: "workspace", detail: ["person:ada"] });
		const { search } = listDrawerLink("acme", open, filters);
		expect(search.detail).toStrictEqual(["person:ada", `list:${filterText(filters)}`]);
		expect(search.view).toBe("workspace");
	});

	it("names the same work as the link that sets those filters on the page", () => {
		const onPage = filterLink("acme", workspace, filters).search;
		const [level] = listDrawerLink("acme", workspace, filters).search.detail;
		expect(level.slice("list:".length)).toBe(filterText(queryOf({ ...onPage, team: undefined })));
		expect(filtersOf(level.slice("list:".length))).toStrictEqual(filters);
	});
});

describe("the links of the Work page", () => {
	it("set a filter and keep the view, the period and the other filters", () => {
		const link = filterLink(
			"acme",
			{ ...workspace, place: ["org:17"] },
			{ type: ["github.issue"] },
		);
		expect(link.to).toBe("/w/$workspaceSlug/work");
		expect(link.params).toStrictEqual({ workspaceSlug: "acme" });
		expect(link.search).toMatchObject({
			view: "workspace",
			team: "core",
			place: ["org:17"],
			type: ["github.issue"],
		});
	});

	it("remove a filter that is set to nothing", () => {
		const link = filterLink("acme", { ...workspace, type: ["github.issue"] }, { type: undefined });
		expect(link.search.type).toBeUndefined();
	});

	it("narrow to a person only in the workspace's view", () => {
		const person = ["member.7"];
		expect(filterLink("acme", workspace, { person }).search.person).toStrictEqual(person);
		expect(filterLink("acme", yours, { person }).search.person).toBeUndefined();
		expect(
			filterLink("acme", { ...yours, person }, { status: ["open"] }).search.person,
		).toBeUndefined();
	});

	it("show all work of one type with the rest of the address kept", () => {
		expect(typeLink("acme", yours, "github.pull_request").search).toMatchObject({
			view: "yours",
			range: "30d",
			type: ["github.pull_request"],
		});
	});

	it("name a group, and leave the view's own group out of the address", () => {
		expect(groupLink("acme", workspace, "type").search.by).toBe("type");
		expect(groupLink("acme", { ...workspace, by: "type" }, "person").search.by).toBeUndefined();
		expect(groupLink("acme", { ...yours, by: "place" }, "type").search.by).toBeUndefined();
		expect(groupLink("acme", workSearchSchema.parse({}), "place").search.by).toBe("place");
	});

	it("open the level of a person by their key in People, over the workspace's view", () => {
		expect(personWorkLink("acme", "member.7")).toStrictEqual({
			to: "/w/$workspaceSlug/work",
			params: { workspaceSlug: "acme" },
			search: { view: "workspace", detail: ["person:member.7"] },
		});
	});
});
