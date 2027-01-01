import { describe, expect, it } from "vitest";

import { parseStructureKey } from "@/integrations/people/structure";

import { chosenIn, peopleSearch, searchFor } from "./people-address";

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
