import { matchSegments } from "@ui-sdk/core/text-match";
import { describe, expect, it } from "vitest";

import type { SettingId } from "@/lib/commands/settings-pages";

import { findMatch, findSettings } from "./find-settings";

const AVAILABLE: SettingId[] = ["connected-accounts", "export", "public-activity", "research"];
const labels = (query: string) => findSettings(query, AVAILABLE).map(({ label }) => label);

describe("findSettings", () => {
	it.each(["privacy", "data"])("finds the export of the person's data for “%s”", (query) => {
		expect(labels(query)).toContain("Export data");
	});

	it("puts a name that starts with the words before a word inside a name", () => {
		const found = labels("a");
		expect(found.indexOf("Account")).toBeLessThan(found.indexOf("Public activity"));
	});

	it("finds nothing for one letter inside a word", () => {
		expect(labels("x")).toStrictEqual([]);
	});

	it("leaves out a setting that the account does not have", () => {
		expect(findSettings("export", [])).toStrictEqual([]);
	});
});

const marked = (name: string, query: string) => {
	const match = findMatch(name, query);
	return matchSegments(name, match === undefined ? [] : [match])
		.map(({ text, match: isMatch }) => (isMatch ? `[${text}]` : text))
		.join("");
};

describe("findMatch", () => {
	it.each([
		["Public activity", "a", "Public [a]ctivity"],
		["Export data", "da", "Export [da]ta"],
		["Export data", "port", "Ex[port] data"],
		["Export data", "x", "Export data"],
	])("in “%s” for “%s” is %s", (name, query, expected) => {
		expect(marked(name, query)).toBe(expected);
	});
});
