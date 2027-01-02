import { describe, expect, it } from "vitest";

import { workSearchSchema } from "@/modules/context/queries/activity/activity-search";
import { filtersOf } from "./work-address";
import { tableQuestion, workQuestion } from "./work-question";

const today = new Date("2026-12-31T10:00:00Z");
const page = { own: false, period: { kind: "preset", preset: "30d" }, today } as const;

/** The text that the read sends for the query of a count, its keys in order. */
function sentFor(query: string) {
	const filters = workQuestion(filtersOf(query), page)?.filters ?? {};
	const sent = new URLSearchParams(
		Object.entries<string | string[] | undefined>(filters).flatMap(([key, value]) =>
			value === undefined ? [] : [value].flat().map((choice) => [key, choice]),
		),
	);
	sent.sort();
	return sent.toString();
}

describe("workQuestion", () => {
	it("asks for the activity of the period of the page, today included", () => {
		expect(workQuestion({ type: ["slack.thread"] }, page)).toStrictEqual({
			filters: {
				type: ["slack.thread"],
				person: undefined,
				of: "activity",
				from: "2026-12-02",
				to: "2027-01-01",
			},
			period: page.period,
		});
	});

	it("asks for the reader's own work in their own view", () => {
		const own = { ...page, own: true };
		expect(workQuestion({ tool: ["github"] }, own)?.filters.person).toStrictEqual(["me"]);
		expect(workQuestion({ person: ["member.7"] }, own)?.filters.person).toStrictEqual(["member.7"]);
	});

	it.each([
		"status=review&type=github.pull_request",
		"from=2026-12-02&stage=merged&to=2027-01-01&type=gitlab.merge_request",
		"from=2026-12-02&of=activity&to=2027-01-01&type=outline.document",
		"measure=merge&tool=github",
		"from=2026-12-02&of=activity&project=7&project=8&to=2027-01-01&tool=gitlab",
	])("sends the query of a count unchanged: %s", (query) => {
		expect(sentFor(query)).toBe(query);
	});

	it("names the days of a query that has its own, and none for the work as it is now", () => {
		const days = { from: "2026-12-07", to: "2026-12-14" };
		expect(workQuestion({ type: ["github.issue"], ...days }, page)).toMatchObject({
			filters: { ...days, of: "activity" },
			period: { kind: "custom", from: new Date(2026, 11, 7), to: new Date(2026, 11, 13) },
		});
		expect(workQuestion({ status: ["open"] }, page)?.period).toBeUndefined();
	});

	it.each(["place=org:17", "q=login", "activity=REPLIED", "status=nearly"])(
		"asks nothing for a filter that the list does not take: %s",
		(query) => {
			expect(workQuestion(filtersOf(`tool=github&${query}`), page)).toBeUndefined();
		},
	);
});

const asked = (search: object) =>
	tableQuestion(workSearchSchema.parse({ view: "workspace", ...search }), page);

describe("tableQuestion", () => {
	const type = "github.pull_request";
	const days = { from: "2026-12-02", to: "2027-01-01" };
	it("asks for the activity of the period while no filter names a fact of stored work", () => {
		expect(asked({ type })).toMatchObject({ filters: { of: "activity", ...days } });
		expect(asked({ type, tool: "github", repository: "19", team: "3" })).toMatchObject({
			filters: { of: "activity", repository: ["19"], team: ["3"], ...days },
		});
	});

	it("asks for open work as it is now, whatever the period", () => {
		const question = asked({ type, status: ["draft", "review"] });
		expect(question?.period).toBeUndefined();
		expect(question?.filters).toMatchObject({
			type: [type],
			status: ["draft", "review"],
			from: undefined,
			to: undefined,
		});
		expect(question?.filters.of).toBeUndefined();
	});

	it.each([
		["a finished status", { status: ["open", "merged"] }],
		["a role", { person: "member.7", role: "reviewed" }],
		["the groups of a status", { by: "status" }],
	])("asks for the work that changed in the period for %s", (_name, search) => {
		const question = asked({ type, ...search });
		expect(question?.filters).toMatchObject(days);
		expect(question?.filters.of).not.toBe("activity");
		expect(question?.period).toBeDefined();
	});

	it("asks on the reader's own view for their role", () => {
		expect(asked({ view: "yours", role: "assignee", status: "open" })?.filters).toMatchObject({
			person: ["me"],
			role: "assignee",
			status: ["open"],
		});
	});
});
