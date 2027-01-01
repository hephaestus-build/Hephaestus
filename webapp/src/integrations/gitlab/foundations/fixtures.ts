import type { Diff } from "@/integrations/gitlab/components/Diff";
import type { Actor } from "@/integrations/gitlab/components/Identity";
import type { LabelInfo } from "@/integrations/gitlab/components/Label";
import type { Note } from "@/integrations/gitlab/components/Note";

import type { Reviewer } from "@/integrations/gitlab/items/pull-request/GitLabReviewers";

import type { NativeProps } from "@/integrations/native";

export const nia = { name: "Nia Vale", handle: "nia-v" } satisfies Actor;
export const remy = { name: "Remy Ives", handle: "remy", role: "Maintainer" } satisfies Actor;
export const sol = { name: "Sol Neri", handle: "sol-n", role: "Developer" } satisfies Actor;
export const bot = { name: "Review apps", handle: "review-apps-bot", type: "bot" } satisfies Actor;
export const path = "harbor/catalog";
export const sha = "cc784f29";
export const priority = { name: "priority::high", color: "dc143c" } satisfies LabelInfo;
export const reviewing = { name: "workflow::in review", color: "6699cc" } satisfies LabelInfo;
export const backend = { name: "backend", color: "1f75cb" } satisfies LabelInfo;
export const help = { name: "help wanted", color: "009966" } satisfies LabelInfo;
export const bug = { name: "type::bug", color: "9400d3" } satisfies LabelInfo;
export const milestone = "Spring release";
export const iteration = "Discovery • Week 3";
export const goal = { iid: 5 };
export const issue = { iid: 87 };

export const reviewers = [
	{ actor: remy, verdict: "CHANGES_REQUESTED" },
	{ actor: sol, verdict: "APPROVED" },
] satisfies Reviewer[];
export const approved = [
	{ actor: remy, verdict: "APPROVED" },
	{ actor: sol, verdict: "APPROVED" },
] satisfies Reviewer[];
export const change = {
	iid: 42,
	title: "Preserve quoted phrases in search",
	additions: 18,
	deletions: 6,
};

export const diff = {
	location: "src/search/query.ts",
	selection: { side: "NEW", startLine: 41, endLine: 41 },
	text: '@@ -40,3 +40,3 @@\n export function terms(query: string) {\n-  return query.split(" ")\n+  return tokenize(query)\n }',
} satisfies Diff;
export const comment = {
	author: remy,
	age: "2 hours ago",
	text: 'A space before "blue sky" adds an empty term. Can we trim the query first?',
};
export const reply = {
	author: nia,
	age: "1 hour ago",
	text: "Applied. The test now covers leading spaces too.",
	reactions: [{ name: "thumbsup", count: 1 }],
};
export const trailingComment = {
	author: remy,
	location: "search/query.test.ts",
	selection: { side: "NEW", startLine: 18, endLine: 21 },
	text: "Could we also cover a trailing space?",
} satisfies Note;

const origin = {
	sourceKey: "harbor",
	provider: "GITLAB",
	name: "GitLab",
	host: "code.example.org",
};
export const preview = {
	to: {
		availability: "AVAILABLE",
		origin,
		kind: "gitlab.merge_request",
		id: "change-42",
		noun: { one: "merge request", many: "merge requests" },
		title: change.title,
		nativeLabel: "!42",
		state: { code: "OPEN", name: "Open" },
		place: {
			availability: "AVAILABLE",
			origin,
			kind: "gitlab.project",
			id: "catalog",
			noun: { one: "project", many: "projects" },
			nativeLabel: path,
		},
	},
	facts: {
		people: [
			{
				role: { code: "REVIEWER", name: "Reviewer" },
				person: {
					availability: "AVAILABLE",
					origin,
					kind: "person",
					id: remy.handle,
					title: remy.name,
					nativeLabel: `@${remy.handle}`,
					noun: { one: "person", many: "people" },
				},
			},
		],
		checks: [
			{
				availability: "AVAILABLE",
				origin,
				kind: "scm.check",
				id: "unit",
				title: "search:unit",
				noun: { one: "job", many: "jobs" },
				state: { code: "FAILURE", name: "Failed" },
			},
		],
		labels: [
			{
				availability: "AVAILABLE",
				origin,
				kind: "scm.label",
				id: "label-backend",
				title: backend.name,
				noun: { one: "label", many: "labels" },
			},
		],
	},
} satisfies NativeProps;
export const evidence = {
	to: preview.to,
	facts: {
		people: [
			{
				role: { code: "COMMENT_AUTHOR", name: "Author" },
				person: {
					availability: "AVAILABLE",
					origin,
					kind: "person",
					id: remy.handle,
					title: remy.name,
					nativeLabel: "remy",
					noun: { one: "person", many: "people" },
				},
			},
		],
		at: new Date("2026-03-16T08:13:00Z"),
		evidence: { kind: "comment", text: comment.text, diff },
	},
} satisfies NativeProps;
export const testDiff = {
	location: trailingComment.location,
	selection: trailingComment.selection,
	text: '@@ -17,1 +17,5 @@\n describe("search", () => {\n+  it("keeps leading spaces out of results", () => {\n+    const terms = search(\'  "blue sky"\')\n+    expect(terms).toEqual(["blue sky"])\n+  })',
} satisfies Diff;
