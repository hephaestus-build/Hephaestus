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

	it("is one tool through its one connection, one team and the days of the page", () => {
		const answer = answered(
			{ tool: ["github"], team: ["core"], from: "2026-03-01", to: "2026-03-31" },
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
		["two tools", { tool: ["github", "gitlab"] }],
		["two teams", { team: ["core", "web"] }],
		["a type without events on the read", { type: ["github.pull_request_review"] }],
		["a type that no tool declares", { type: ["scm.pull_request"] }],
		["a type of a tool with no code work", { type: ["slack.thread"] }],
		["a tool that the reader sees no connection of", { tool: ["outline"] }],
		["a type of another tool than the query names", { type: ["github.issue"], tool: ["gitlab"] }],
	])("is nothing for %s, so no wider list shows", (_name, query) => {
		expect(answered(query, code)).toBeUndefined();
	});

	it("is nothing for GitHub with two organizations beside a GitLab group, never one of the two", () => {
		const organizations = [site("GITHUB", "gh-a"), site("GITHUB", "gh-b")];
		const three = sites([...organizations, site("GITLAB", "gl")]);
		expect(answered({ tool: ["github"] }, three)).toBeUndefined();
		expect(answered({ type: ["github.issue"] }, three)).toBeUndefined();
		expect(answered({ tool: ["gitlab"] }, three)?.selection.repo).toStrictEqual(["source:gl"]);
	});

	it("is all connections together for a tool that has every connection of the workspace", () => {
		const organizations = [site("GITHUB", "gh-a"), site("GITHUB", "gh-b")];
		const answer = answered({ tool: ["github"], type: ["github.issue"] }, sites(organizations));
		expect(answer?.selection.timelineRepo).toStrictEqual(["source:*"]);
		expect(answer?.type?.key).toBe("github.issue");
		// All connections together would also list the work of the other tool.
		expect(
			answered({ tool: ["github"] }, sites(organizations, [site("SLACK", "sl")])),
		).toBeUndefined();
	});

	it("is nothing for all connections under a team, which the read cannot combine", () => {
		const organizations = sites([site("GITHUB", "gh-a"), site("GITHUB", "gh-b")]);
		expect(answered({ tool: ["github"], team: ["core"] }, organizations)).toBeUndefined();
		expect(answered({ team: ["core"] }, code)).toBeUndefined();
		// One connection has its own teams.
		expect(answered({ team: ["core"] }, sites([site("GITHUB", "gh")]))?.team).toBe("core");
	});

	it("is nothing for a tool that holds no code work, and for a workspace without code", () => {
		const mixed = sites([site("GITHUB", "gh")], [site("SLACK", "sl")]);
		expect(answered({ tool: ["slack"] }, mixed)).toBeUndefined();
		expect(answered({}, sites([], [site("SLACK", "sl")]))).toBeUndefined();
		expect(
			answered({ tool: ["github"] }, sites([site("GITHUB", "gh", "UNAVAILABLE")])),
		).toBeUndefined();
	});
});
