import { describe, expect, it } from "vitest";

import { parseWorkPage } from "~/shared/work-url";

describe("parseWorkPage", () => {
	it.each([
		["https://github.com/octo/repo/pull/12", "GITHUB", "PULL_REQUEST", "octo/repo", 12],
		["https://github.com/octo/repo/pull/12/files", "GITHUB", "PULL_REQUEST", "octo/repo", 12],
		[
			"https://github.com/octo/repo/pull/12/commits/abc1234",
			"GITHUB",
			"PULL_REQUEST",
			"octo/repo",
			12,
		],
		["https://github.com/octo/repo/issues/7?q=1#comment", "GITHUB", "ISSUE", "octo/repo", 7],
		["https://ghe.example.com/octo/repo/pull/3", "GITHUB", "PULL_REQUEST", "octo/repo", 3],
		[
			"https://gitlab.lrz.de/group/sub/project/-/merge_requests/1/reports",
			"GITLAB",
			"MERGE_REQUEST",
			"group/sub/project",
			1,
		],
		[
			"https://gitlab.example.test/a/b/-/merge_requests/5/diffs",
			"GITLAB",
			"MERGE_REQUEST",
			"a/b",
			5,
		],
		["https://gitlab.example.test/a/b/-/issues/5", "GITLAB", "ISSUE", "a/b", 5],
		["https://gitlab.example.test/a/b.c/-/work_items/5", "GITLAB", "ISSUE", "a/b.c", 5],
	])("reads %s", (href, provider, kind, repository, number) => {
		expect(parseWorkPage(href)).toMatchObject({ provider, kind, repository, number });
	});

	it("drops sub-page, query and fragment from the canonical address", () => {
		expect(
			parseWorkPage("https://gitlab.example.test/g/p/-/merge_requests/9/pipelines?tab=x#note_1")
				?.canonicalUrl,
		).toBe("https://gitlab.example.test/g/p/-/merge_requests/9");
		expect(parseWorkPage("https://GitHub.com/octo/repo/pull/12/checks")?.canonicalUrl).toBe(
			"https://github.com/octo/repo/pull/12",
		);
	});

	it("tells a GitLab issue and merge request with the same number apart", () => {
		const issue = parseWorkPage("https://gitlab.example.test/g/p/-/issues/4");
		const mergeRequest = parseWorkPage("https://gitlab.example.test/g/p/-/merge_requests/4");
		expect(issue?.kind).toBe("ISSUE");
		expect(mergeRequest?.kind).toBe("MERGE_REQUEST");
		expect(issue?.canonicalUrl).not.toBe(mergeRequest?.canonicalUrl);
	});

	it.each([
		"https://github.com/octo/repo/pulls",
		"https://github.com/octo/repo/pull/12.diff",
		"https://github.com/octo/repo/pull/12/unknown",
		"https://github.com/octo/repo/issues/7/files",
		"https://github.com/octo/repo/pull/0",
		"https://github.com/octo/repo/pull/99999999999",
		"https://github.com/octo/repo/pull/012",
		"https://github.com/octo%2Frepo/x/pull/1",
		"https://github.com/octo/../repo/pull/1",
		"https://user:pass@github.com/octo/repo/pull/1",
		"https://gitlab.example.test/groups/g/-/work_items/3",
		"https://gitlab.example.test/p/-/issues/3",
		"https://gitlab.example.test/g/p/-/issues/3/diffs",
		"https://gitlab.example.test/g/p/-/epics/3",
		"https://gitlab.example.test/g/p/-/merge_requests/3/diffs/extra",
		"javascript:alert(1)",
		"chrome://extensions",
		"not a url",
	])("refuses %s", (href) => {
		expect(parseWorkPage(href)).toBeUndefined();
	});
});

describe("the view a work page shows", () => {
	it.each([
		["https://github.com/octo/repo/pull/12", "overview"],
		["https://github.com/octo/repo/pull/12/files", "changes"],
		["https://github.com/octo/repo/pull/12/changes", "changes"],
		["https://github.com/octo/repo/pull/12/commits", "overview"],
		["https://github.com/octo/repo/issues/7", "overview"],
		["https://gitlab.example.test/g/p/-/merge_requests/4/diffs", "changes"],
		["https://gitlab.example.test/g/p/-/merge_requests/4/pipelines", "overview"],
	])("%s is the %s", (href, view) => {
		expect(parseWorkPage(href)?.view).toBe(view);
	});
});
