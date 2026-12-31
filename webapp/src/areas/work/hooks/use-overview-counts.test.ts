import { describe, expect, it } from "vitest";

import type { Tool, WorkType } from "@/api/types.gen";

import { countedRequestTypes } from "./use-overview-counts";

const type = (key: string, kind: string, many: string, statuses: WorkType["statuses"] = []) =>
	({
		key,
		kind,
		name: { one: many.slice(0, -1), many },
		statuses,
		events: [],
		group: "",
		onWork: [],
		part: { one: "part", many: "parts" },
		peopleRoles: [],
		roles: [],
	}) satisfies WorkType;
const tool = (key: Tool["key"], name: string, types: WorkType[]) =>
	({ key, name, types, activities: [], placeKinds: [] }) satisfies Tool;

const REVIEW = { code: "review", label: "Review requested", open: true };
const TOOLS = [
	tool("GITHUB", "GitHub", [
		type("github.pull_request", "scm.pull_request", "pull requests", [REVIEW]),
		type("github.issue", "scm.issue", "issues"),
	]),
	tool("GITLAB", "GitLab", [type("gitlab.merge_request", "scm.pull_request", "merge requests")]),
	tool("SLACK", "Slack", [type("slack.thread", "chat.thread", "threads")]),
];

const GITHUB = { provider: "GITHUB", sourceKey: "github:1" };
const GITHUB_TWO = { provider: "GITHUB", sourceKey: "github:2" };
const GITLAB = { provider: "GITLAB", sourceKey: "gitlab:1" };
const SLACK = { provider: "SLACK", sourceKey: "slack:1" };

const typesOf = (
	choices: readonly { provider: string; sourceKey: string }[],
	codeSources: readonly string[],
	search: { team?: string; repo?: readonly string[] } = {},
) => countedRequestTypes({ tools: TOOLS, selection: { choices, codeSources }, search });
const keysOf = (...asked: Parameters<typeof typesOf>) => typesOf(...asked).map(({ key }) => key);

describe("countedRequestTypes", () => {
	it("names the type of requests of each code tool that the page reads, in the tool's words", () => {
		expect(typesOf([GITHUB, GITLAB, SLACK], [GITHUB.sourceKey, GITLAB.sourceKey])).toStrictEqual([
			{
				key: "github.pull_request",
				label: "Pull requests",
				provider: "GITHUB",
				kind: "scm.pull_request",
				statuses: [REVIEW],
			},
			{
				key: "gitlab.merge_request",
				label: "Merge requests",
				provider: "GITLAB",
				kind: "scm.pull_request",
				statuses: [],
			},
		]);
	});

	it("names a tool once, also with two connections", () => {
		expect(keysOf([GITHUB, GITHUB_TWO], [GITHUB.sourceKey, GITHUB_TWO.sourceKey])).toStrictEqual([
			"github.pull_request",
		]);
	});

	it("names no type of a tool of which the page reads only one connection of two", () => {
		expect(keysOf([GITHUB, GITHUB_TWO, GITLAB], [GITHUB.sourceKey])).toStrictEqual([]);
	});

	it("names no type where the page reads no code", () => {
		expect(keysOf([GITHUB, SLACK], [])).toStrictEqual([]);
	});

	it("names no type under a team or a repository, which the count cannot take", () => {
		expect(keysOf([GITHUB], [GITHUB.sourceKey], { team: "team:1" })).toStrictEqual([]);
		expect(keysOf([GITHUB], [GITHUB.sourceKey], { repo: ["acme/api"] })).toStrictEqual([]);
	});

	it("names no type before the tools are read", () => {
		expect(
			countedRequestTypes({
				tools: [],
				selection: { choices: [GITHUB], codeSources: [GITHUB.sourceKey] },
				search: {},
			}),
		).toStrictEqual([]);
	});
});
