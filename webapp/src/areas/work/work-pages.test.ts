import { describe, expect, it } from "vitest";

import { workSearchSchema } from "./activity/activity-search";
import {
	filterLink,
	filtersOf,
	filterText,
	groupLink,
	groupOf,
	groupsOf,
	personWorkLink,
	typeLink,
} from "./work-pages";

const yours = workSearchSchema.parse({ view: "yours", range: "30d" });
const workspace = workSearchSchema.parse({ view: "workspace", team: "core" });
const none = {
	connection: undefined,
	type: undefined,
	status: undefined,
	place: undefined,
	person: undefined,
};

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

describe("the one text of a filter", () => {
	const filters = {
		...none,
		type: ["gitlab.merge_request"],
		status: ["open", "merged"],
		place: ["org:17", "group 9/web"],
	};

	it("writes the keys as an address does, in one order", () => {
		expect(filterText(filters)).toBe(
			"type=gitlab.merge_request&status=open&status=merged&place=org%3A17&place=group+9%2Fweb",
		);
		expect(filterText(none)).toBe("");
	});

	it("reads back as the same filters", () => {
		expect(filtersOf(filterText(filters))).toStrictEqual(filters);
		expect(filterText(filtersOf(filterText(filters)))).toBe(filterText(filters));
	});

	it("is the same for the same filters set in another order", () => {
		const { type, place, ...rest } = filters;
		expect(filterText({ place, ...rest, type })).toBe(filterText(filters));
	});

	it("is the text of the address that the link of those filters opens", () => {
		const { search } = filterLink("acme", workspace, filters);
		expect(filterText(search)).toBe(filterText(filters));
		expect(filtersOf(filterText(search))).toStrictEqual(filters);
	});

	it.each(["", "item:9012", "view=workspace&team=core", "type=&status="])(
		"names no filter as %j",
		(text) => {
			expect(filtersOf(text)).toStrictEqual(none);
		},
	);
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
