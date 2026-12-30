import { describe, expect, it } from "vitest";

import { workSearchSchema } from "./activity/activity-search";
import {
	filterLink,
	groupLink,
	groupOf,
	groupsOf,
	personWorkLink,
	queryOf,
	typeLink,
} from "./work-pages";

const yours = workSearchSchema.parse({ view: "yours", range: "30d" });
const workspace = workSearchSchema.parse({ view: "workspace", team: "core" });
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
				by: "place",
				tool: "github",
				type: "gitlab.merge_request",
				status: "open",
				place: "org:17",
				person: "member.7",
			}),
		).toMatchObject({
			by: "place",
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

	it("takes the tool of the page's own connection, unless the address names a tool", () => {
		const page = workSearchSchema.parse({ view: "yours", source: "gh" });
		const connections = [
			{ name: "GitHub", provider: "GITHUB", sourceKey: "gh" },
			{ name: "GitLab", provider: "GITLAB", sourceKey: "gl" },
		];
		expect(queryOf(page, connections)).toStrictEqual({ tool: ["github"] });
		expect(queryOf({ ...page, tool: ["gitlab"] }, connections)).toStrictEqual({
			tool: ["gitlab"],
		});
		// A connection that the reader does not see names no tool.
		expect(queryOf(page)).toStrictEqual({});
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

	it("set a tool in place of the page's own connection, and without its repositories", () => {
		const page = workSearchSchema.parse({ view: "workspace", source: "gh", repo: ["acme/web"] });
		const { search } = filterLink("acme", page, { tool: ["gitlab"] });
		expect([search.tool, search.source, search.repo]).toStrictEqual([
			["gitlab"],
			undefined,
			undefined,
		]);
		// A link without a tool, such as "Show in table" of a list, keeps the connection.
		for (const patch of [{ tool: undefined, type: ["github.issue"] }, { type: ["github.issue"] }]) {
			const kept = filterLink("acme", page, patch).search;
			expect([kept.source, kept.repo]).toStrictEqual(["gh", ["acme/web"]]);
		}
	});

	it("set or remove the one team of the page, and keep it otherwise", () => {
		expect(filterLink("acme", workspace, { team: ["web", "core"] }).search.team).toBe("web");
		expect(filterLink("acme", workspace, { team: undefined }).search.team).toBeUndefined();
		expect(filterLink("acme", workspace, { type: ["github.issue"] }).search.team).toBe("core");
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
