import { describe, expect, it } from "vitest";

import { countedRequestTypes } from "./use-overview-counts";

const GITHUB = { provider: "GITHUB", sourceKey: "github:1" };
const GITHUB_TWO = { provider: "GITHUB", sourceKey: "github:2" };
const GITLAB = { provider: "GITLAB", sourceKey: "gitlab:1" };
const SLACK = { provider: "SLACK", sourceKey: "slack:1" };

const typesOf = (
	choices: readonly { provider: string; sourceKey: string }[],
	codeSources: readonly string[],
	search: { team?: string; repo?: readonly string[] } = {},
) => countedRequestTypes({ selection: { choices, codeSources }, search }).map(({ key }) => key);

describe("countedRequestTypes", () => {
	it("names the type of requests of each code tool that the page reads", () => {
		expect(typesOf([GITHUB, GITLAB, SLACK], [GITHUB.sourceKey, GITLAB.sourceKey])).toStrictEqual([
			"github.pull_request",
			"gitlab.merge_request",
		]);
	});

	it("names a tool once, also with two connections", () => {
		expect(typesOf([GITHUB, GITHUB_TWO], [GITHUB.sourceKey, GITHUB_TWO.sourceKey])).toStrictEqual([
			"github.pull_request",
		]);
	});

	it("names no type of a tool of which the page reads only one connection of two", () => {
		expect(typesOf([GITHUB, GITHUB_TWO, GITLAB], [GITHUB.sourceKey])).toStrictEqual([]);
	});

	it("names no type where the page reads no code", () => {
		expect(typesOf([GITHUB, SLACK], [])).toStrictEqual([]);
	});

	it("names no type under a team or a repository, which the count cannot take", () => {
		expect(typesOf([GITHUB], [GITHUB.sourceKey], { team: "team:1" })).toStrictEqual([]);
		expect(typesOf([GITHUB], [GITHUB.sourceKey], { repo: ["acme/api"] })).toStrictEqual([]);
	});
});
