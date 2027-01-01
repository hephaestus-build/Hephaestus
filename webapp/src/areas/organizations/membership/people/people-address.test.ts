import { describe, expect, it } from "vitest";

import { parseStructureKey } from "@/domain/people/structure";

import { chosenIn, manageSearchOf, peopleSearch, searchFor, viewSearchOf } from "./people-address";

describe("the address of People", () => {
	it("reads a team whose id the router gives as a number", () => {
		expect(chosenIn(peopleSearch.parse({ tool: "GITHUB", team: 42 }))).toBe("github.team.42");
	});

	it("writes an id that is a number without quotes, and other text as it is", () => {
		expect(searchFor("github.team.42")).toStrictEqual({ tool: "GITHUB", team: 42 });
		expect(searchFor("gitlab.group.subgroup-12")).toStrictEqual({
			tool: "GITLAB",
			group: "subgroup-12",
		});
		expect(searchFor("github.organization.007")).toStrictEqual({
			tool: "GITHUB",
			organization: "007",
		});
		expect(searchFor()).toStrictEqual({});
	});

	it("keeps the search and a GitHub team for the Manage page, and nothing else", () => {
		expect(
			manageSearchOf({ q: "ada", tool: "GITHUB", team: 42, show: "members-without-account" }),
		).toStrictEqual({ q: "ada", team: 42 });
		expect(manageSearchOf({ q: "", tool: "GITLAB", group: 7, detail: ["person:1"] })).toStrictEqual(
			{ q: undefined, team: undefined },
		);
		// People shows the organization when an address names both.
		expect(manageSearchOf({ tool: "GITHUB", organization: 1, team: 42 }).team).toBeUndefined();
	});

	it("keeps the search and the team of the Manage page for People, and nothing else", () => {
		expect(viewSearchOf({ q: "ada", team: "42", page: 3, sort: "username" })).toStrictEqual({
			q: "ada",
			tool: "GITHUB",
			team: 42,
		});
		expect(viewSearchOf({ page: 3 })).toStrictEqual({ q: undefined });
		expect(viewSearchOf({ team: "all" })).toStrictEqual({ q: undefined });
		expect(
			chosenIn(peopleSearch.parse(viewSearchOf(manageSearchOf({ tool: "GITHUB", team: 42 })))),
		).toBe("github.team.42");
	});

	it("reads the address of another page, which a link sees while its page changes", () => {
		const other = { view: "yours", detail: [7, "practice:x"], q: 12, team: {}, tool: ["a"] };
		expect(manageSearchOf(other)).toStrictEqual({ q: undefined, team: undefined });
		expect(viewSearchOf(other)).toStrictEqual({ q: "12" });
	});

	it("ignores a filter that belongs to another tool", () => {
		expect(chosenIn(peopleSearch.parse({ tool: "GITLAB", team: 42 }))).toBeUndefined();
		expect(chosenIn(peopleSearch.parse({ team: 42 }))).toBeUndefined();
	});

	it("opens the list of a group of the strip, and everybody for a word it does not know", () => {
		expect(peopleSearch.parse({ show: "members-without-account" }).show).toBe(
			"members-without-account",
		);
		expect(peopleSearch.parse({ show: "everything", q: "ada" })).toMatchObject({ q: "ada" });
		expect(peopleSearch.parse({ show: "everything" }).show).toBeUndefined();
		expect(peopleSearch.parse({ show: ["accounts-without-member"] }).show).toBeUndefined();
	});

	it("keeps the dots of an id", () => {
		expect(parseStructureKey("gitlab.group.a.b")).toStrictEqual({
			tool: "gitlab",
			noun: "group",
			id: "a.b",
		});
		expect(parseStructureKey("gitlab.group")).toBeUndefined();
	});
});
