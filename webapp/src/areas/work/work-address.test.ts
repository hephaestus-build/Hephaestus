import { describe, expect, it } from "vitest";

import { filtersOf, filterText, narrow, parseWorkQuery, type WorkQuery } from "./work-address";

const query: WorkQuery = {
	connection: ["github/cloud"],
	type: ["gitlab.merge_request", "github.pull_request"],
	status: ["review_requested"],
	place: ["org:17", "group 9/web"],
	person: ["me"],
	team: ["core"],
	role: "reviewer",
	from: "2026-12-01",
	to: "2026-12-31",
	q: "cache & retry",
};

describe("a work query", () => {
	it("is empty for an address without filters, for no address and for text", () => {
		expect(parseWorkQuery({})).toStrictEqual({});
		expect(parseWorkQuery(undefined)).toStrictEqual({});
		expect(parseWorkQuery("type=github.issue")).toStrictEqual({});
		expect(parseWorkQuery({ view: "workspace", by: "place", detail: ["item:9"] })).toStrictEqual(
			{},
		);
	});

	it("reads every filter, one choice as a list of one", () => {
		expect(parseWorkQuery({ ...query, type: "github.issue", view: "yours" })).toStrictEqual({
			...query,
			type: ["github.issue"],
		});
	});

	it.each([
		["an empty choice", { type: ["", "github.issue"] }, { type: ["github.issue"] }],
		["a repeated choice", { place: ["a", "a", "b"] }, { place: ["a", "b"] }],
		["a choice that is too long", { person: ["p".repeat(129)] }, {}],
		["a choice that is no text", { status: [7], team: { key: "core" } }, {}],
		["an empty value", { role: "", q: "" }, {}],
		["a value that is a list", { from: ["2026-12-01", "2026-12-02"] }, {}],
	])("drops %s and keeps the rest", (_name, raw, expected) => {
		expect(parseWorkQuery({ ...raw, connection: "github/cloud" })).toStrictEqual({
			...expected,
			connection: ["github/cloud"],
		});
	});

	it("keeps at most 32 choices of one filter", () => {
		const many = Array.from({ length: 40 }, (_unused, index) => `t${index}`);
		expect(parseWorkQuery({ type: many }).type).toHaveLength(32);
	});
});

describe("the text of a work query", () => {
	const written =
		"connection=github%2Fcloud&type=gitlab.merge_request&type=github.pull_request" +
		"&status=review_requested&place=org%3A17&place=group+9%2Fweb&person=me&team=core" +
		"&role=reviewer&from=2026-12-01&to=2026-12-31&q=cache+%26+retry";

	it("names every filter, in one order", () => {
		expect(filterText(query)).toBe(written);
		expect(filterText({})).toBe("");
	});

	it("is the same for the same filters in another order", () => {
		const { connection, q, ...rest } = query;
		expect(filterText({ q, ...rest, connection })).toBe(written);
	});

	it("reads back as the same query, and writes back as the same text", () => {
		expect(filtersOf(written)).toStrictEqual(query);
		expect(filterText(filtersOf(written))).toBe(written);
		expect(filtersOf("")).toStrictEqual({});
	});

	it("reads the query of a count in the order that the count gave", () => {
		expect(filtersOf("person=me&role=reviewer&status=review_requested")).toStrictEqual({
			status: ["review_requested"],
			person: ["me"],
			role: "reviewer",
		});
	});

	it("keeps a key that it does not name, and gives it on unchanged", () => {
		const counted = filtersOf("type=github.pull_request&lane=draft&stage=opened&lane=review");
		expect(counted).toStrictEqual({
			type: ["github.pull_request"],
			rest: "lane=draft&stage=opened&lane=review",
		});
		expect(filterText(counted)).toBe(
			"type=github.pull_request&lane=draft&stage=opened&lane=review",
		);
		expect(filtersOf(filterText(counted))).toStrictEqual(counted);
	});

	it("drops what is no query, and never throws", () => {
		expect(filtersOf("item:9012")).toStrictEqual({ rest: "item%3A9012=" });
		expect(filtersOf("type=&status=")).toStrictEqual({});
		expect(filtersOf(`lane=${"x".repeat(2100)}`)).toStrictEqual({});
	});
});

describe("narrowing a work query", () => {
	it("sets the filters of the step and keeps the others", () => {
		expect(narrow(query, { status: ["open"], place: ["org:17"] })).toStrictEqual({
			...query,
			status: ["open"],
			place: ["org:17"],
		});
	});

	it("goes back when the step's filter is set to nothing", () => {
		const further = narrow({ type: ["github.issue"] }, { person: ["member.7"] });
		expect(further).toStrictEqual({ type: ["github.issue"], person: ["member.7"] });
		expect(narrow(further, { person: undefined })).toStrictEqual({ type: ["github.issue"] });
	});

	it("keeps the keys of a count that it does not name", () => {
		expect(narrow({ rest: "lane=draft" }, { type: ["github.pull_request"] })).toStrictEqual({
			type: ["github.pull_request"],
			rest: "lane=draft",
		});
	});
});
