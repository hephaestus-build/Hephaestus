import { expect, it, vi } from "vitest";
import {
	AUTOMATION,
	gitLabUser,
	PEOPLE,
	peopleOf,
	readyPeople,
} from "@/stories/activity-story-data";
import { workspacePeopleState } from "./workspace-people";

const data = peopleOf(PEOPLE, { automation: AUTOMATION });
const single = readyPeople(data);
const account = data.people[0];
if (!account) {
	throw new Error("Missing person");
}
function ready(state: ReturnType<typeof workspacePeopleState>) {
	if (state.status !== "ready") {
		throw new Error("Expected people");
	}
	return state;
}

it("orders by latest activity, keeps automation apart and leaves the query cache alone", () => {
	const before = data.people.map((row) => row.person.login);
	const state = ready(workspacePeopleState(single));
	expect(state.people.map((row) => row.account.person.login)).toStrictEqual([
		"bob",
		"ada",
		"chen",
		"dana",
		"elodie",
	]);
	expect(state.automation).toHaveLength(AUTOMATION.length);
	expect(data.people.map((row) => row.person.login)).toStrictEqual(before);
});

it("keeps the same login and id on separate tools and ignores an inaccessible group", () => {
	const lab = gitLabUser(account.person);
	const state = ready(
		workspacePeopleState(single, {
			status: "ready",
			groups: [
				{ source: account.person.reference, people: { ...data, people: [account] } },
				{
					source: lab.reference,
					people: { ...data, people: [{ ...account, person: lab }], automation: [] },
				},
				{ source: { availability: "UNAVAILABLE" }, people: data },
			],
		}),
	);
	expect(state.people.map((row) => [row.origin?.provider, row.canOpen])).toStrictEqual([
		["GITHUB", true],
		["GITLAB", true],
	]);
});
it("does not fall back to another scope during loading or on refusal", () => {
	const failed = {
		status: "error",
		error: new Error("Unavailable"),
		pending: false,
		onRetry: vi.fn(),
	} as const;
	expect(workspacePeopleState(single, { status: "loading" })).toStrictEqual({ status: "loading" });
	expect(workspacePeopleState(single, failed)).toBe(failed);
});
it("does not link an ambiguous login, including a match in automation", () => {
	const state = ready(
		workspacePeopleState(
			readyPeople({ ...data, people: [account], automation: [{ ...account, kind: "BOT" }] }),
		),
	);
	expect(state.people[0]?.canOpen).toBe(false);
});
