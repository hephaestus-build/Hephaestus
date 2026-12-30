import { describe, expect, it } from "vitest";

import type { ProviderReference } from "@/api/types.gen";

import { answered } from "./use-work-list";

function site(provider: string, sourceKey: string, availability = "AVAILABLE"): ProviderReference {
	return {
		availability,
		id: sourceKey,
		kind: "tool",
		noun: { one: "tool", many: "tools" },
		origin: { name: provider, provider, sourceKey },
	};
}

const sites = (activitySources: ProviderReference[], workSources: ProviderReference[] = []) => ({
	workspace: { activitySources, workSources },
	grants: [],
});
const code = sites([site("GITHUB", "gh"), site("GITLAB", "gl")]);

describe("what the activity read answers of a work query", () => {
	it("is all code work for a query without filters", () => {
		const answer = answered({}, code);
		expect(answer?.type).toBeUndefined();
		expect(answer?.events).toBeUndefined();
		expect(answer?.selection.timelineRepo).toStrictEqual(["source:*"]);
	});

	it("is one type through the one connection of its tool", () => {
		const answer = answered({ type: ["gitlab.merge_request"] }, code);
		expect(answer?.type?.label).toBe("Merge requests");
		expect(answer?.events).toStrictEqual([
			"PULL_REQUEST_OPENED",
			"PULL_REQUEST_MERGED",
			"PULL_REQUEST_CLOSED",
		]);
		expect(answer?.selection.repo).toStrictEqual(["source:gl"]);
	});

	it("is one connection, one team and the days of the page", () => {
		const answer = answered(
			{ connection: ["gh"], team: ["core"], from: "2026-03-01", to: "2026-03-31" },
			code,
		);
		expect(answer?.selection.repo).toStrictEqual(["source:gh"]);
		expect(answer?.team).toBe("core");
	});

	it.each([
		["a status", { status: ["open"] }],
		["a place", { place: ["org:17"] }],
		["a person", { person: ["member.7"] }],
		["a role", { role: "reviewer" }],
		["a search", { q: "cache" }],
		["a key of a count that it does not name", { rest: "lane=draft" }],
		["two types", { type: ["github.pull_request", "github.issue"] }],
		["two connections", { connection: ["gh", "gl"] }],
		["two teams", { team: ["core", "web"] }],
		["a type without events on the read", { type: ["github.pull_request_review"] }],
		["a type that no tool declares", { type: ["scm.pull_request"] }],
		["a type of a tool with no code work", { type: ["slack.thread"] }],
		["a connection that the reader cannot read", { connection: ["other"] }],
		["a type with the connection of another tool", { type: ["github.issue"], connection: ["gl"] }],
	])("is nothing for %s, so no wider list shows", (_name, query) => {
		expect(answered(query, code)).toBeUndefined();
	});

	it("is nothing for a type of a tool with two connections and none chosen", () => {
		const two = sites([site("GITHUB", "gh"), site("GITHUB", "ghe")]);
		expect(answered({ type: ["github.issue"] }, two)).toBeUndefined();
		expect(
			answered({ type: ["github.issue"], connection: ["ghe"] }, two)?.selection.repo,
		).toStrictEqual(["source:ghe"]);
	});

	it("is nothing for a connection that holds no code work, and for a workspace without code", () => {
		const mixed = sites([site("GITHUB", "gh")], [site("SLACK", "sl")]);
		expect(answered({ connection: ["sl"] }, mixed)).toBeUndefined();
		expect(answered({}, sites([], [site("SLACK", "sl")]))).toBeUndefined();
		expect(
			answered({ connection: ["gh"] }, sites([site("GITHUB", "gh", "UNAVAILABLE")])),
		).toBeUndefined();
	});
});
