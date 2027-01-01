import { describe, expect, it } from "vitest";

import { workFilterChoices } from "./work-filters";

const type = (key: string, kind: string, many: string, codes: string[] = []) => ({
	key,
	kind,
	name: { one: many.slice(0, -1), many },
	statuses: codes.map((code) => ({ code, label: `${many}: ${code}`, open: true })),
});
const github = {
	key: "GITHUB",
	name: "GitHub",
	types: [
		type("github.pull_request", "github.pull_request", "pull requests", ["draft", "merged"]),
		type("github.issue", "github.issue", "issues", ["open", "closed"]),
		type("github.repository", "github.repository", "repositories"),
	],
};
const gitlab = {
	key: "GITLAB",
	name: "GitLab",
	types: [type("gitlab.issue", "github.issue", "issues", ["open", "closed"])],
};
const slack = {
	key: "SLACK",
	name: "Slack",
	types: [type("slack.thread", "slack.thread", "threads")],
};
const tools = [github, gitlab, slack];

const labels = (choices: readonly { label: string }[]) => choices.map(({ label }) => label);

describe("workFilterChoices", () => {
	it("offers the types that a list has, and names the tool of a word that two tools share", () => {
		expect(labels(workFilterChoices(tools, {}).types)).toStrictEqual([
			"Pull requests",
			"Issues (GitHub)",
			"Issues (GitLab)",
			"Threads",
		]);
		expect(labels(workFilterChoices(tools, { tool: ["github"] }).types)).toStrictEqual([
			"Pull requests",
			"Issues",
		]);
	});

	it("offers the statuses of one type, in the words of its tool", () => {
		expect(workFilterChoices(tools, {}).statuses).toStrictEqual([]);
		expect(
			workFilterChoices(tools, { type: ["github.issue", "gitlab.issue"] }).statuses,
		).toStrictEqual([]);
		expect(workFilterChoices(tools, { type: ["github.pull_request"] }).statuses).toStrictEqual([
			{ value: "draft", label: "pull requests: draft" },
			{ value: "merged", label: "pull requests: merged" },
		]);
	});

	it("leaves out a status that the list of work does not take", () => {
		const outline = {
			key: "OUTLINE",
			name: "Outline",
			types: [type("outline.document", "outline.document", "documents", ["unresolved"])],
		};
		const { statuses, roles } = workFilterChoices([outline], { tool: ["outline"] });
		expect([statuses, roles]).toStrictEqual([[], []]);
	});

	it("offers the roles that a person has in the types, and none for work without them", () => {
		expect(labels(workFilterChoices(tools, { type: ["github.pull_request"] }).roles)).toStrictEqual(
			["Author", "Assignee", "Review requested", "Reviewed"],
		);
		expect(labels(workFilterChoices(tools, { type: ["github.issue"] }).roles)).toStrictEqual([
			"Author",
			"Assignee",
		]);
		expect(workFilterChoices(tools, { tool: ["slack"] }).roles).toStrictEqual([]);
	});
});
