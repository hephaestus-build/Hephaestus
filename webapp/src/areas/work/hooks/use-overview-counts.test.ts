import { describe, expect, it } from "vitest";

import type { Tool, WorkType } from "@/api/types.gen";

import { countedTypes, requestTypesOf } from "./use-overview-counts";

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
		type("github.pull_request", "github.pull_request", "pull requests", [REVIEW]),
		type("github.issue", "github.issue", "issues"),
	]),
	tool("GITLAB", "GitLab", [
		type("gitlab.merge_request", "gitlab.merge_request", "merge requests"),
	]),
	tool("SLACK", "Slack", [type("slack.thread", "slack.thread", "threads")]),
];

const keysOf = (tools?: readonly string[]) => countedTypes(TOOLS, tools).map(({ key }) => key);

describe("countedTypes", () => {
	it("names among the types the requests of each code tool in the tool's words", () => {
		expect(requestTypesOf(countedTypes(TOOLS))).toStrictEqual([
			{
				key: "github.pull_request",
				label: "Pull requests",
				noun: { one: "pull request", many: "pull requests" },
				provider: "GITHUB",
				kind: "github.pull_request",
				statuses: [REVIEW],
			},
			{
				key: "gitlab.merge_request",
				label: "Merge requests",
				noun: { one: "merge request", many: "merge requests" },
				provider: "GITLAB",
				kind: "gitlab.merge_request",
				statuses: [],
			},
		]);
	});

	it("names every type of the tools, in the order of the tools", () => {
		expect(keysOf()).toStrictEqual([
			"github.pull_request",
			"github.issue",
			"gitlab.merge_request",
			"slack.thread",
		]);
	});

	it("names only the types of the chosen tools", () => {
		expect(keysOf(["gitlab"])).toStrictEqual(["gitlab.merge_request"]);
		expect(keysOf(["figma"])).toStrictEqual([]);
	});

	it("names no type before the tools are read", () => {
		expect(countedTypes([])).toStrictEqual([]);
	});
});
