import { assert, describe, expect, it } from "vitest";

import type { ActivityWork, UserInfo, WorkItem } from "@/api/types.gen";
import { atlasWeek } from "@/stories/atlas-activity";
import { exampleReference } from "@/stories/integrations/test-data";

import { sourceActivityMarkdown, workLogMarkdown, workLogTitle } from "./work-log-markdown";

const person = (login: string, title: string): UserInfo => ({
	id: login === "ada" ? 1 : 2,
	login,
	reference: exampleReference({
		kind: "person",
		provider: "GITHUB",
		id: login,
		nativeLabel: login,
		title,
	}),
});

const reference = exampleReference({
	kind: "scm.pull_request",
	provider: "GITHUB",
	id: "1",
	nativeLabel: "#123",
	title: "Group the timeline by work",
	path: "hephaestus-build/Hephaestus",
	url: "https://github.com/hephaestus-build/Hephaestus/pull/123",
});
const pullRequest: WorkItem = {
	id: 1,
	type: "PULL_REQUEST",
	reference,
	state: "MERGED",
	isDraft: false,
};

const reviewed: ActivityWork = {
	id: "work:1",
	work: pullRequest,
	actions: [
		{ kind: "REVIEW_APPROVED", count: 1 },
		{ kind: "CODE_COMMENTED", count: 3 },
	],
	occurrences: [],
	hasLinkedWork: false,
	lastOccurredAt: new Date(2026, 8, 27, 10),
	people: [person("ada", "Ada Lovelace"), person("bob", "Bob Brenner")],
};

const gone: ActivityWork = {
	id: "event:5f0c",
	actions: [{ kind: "PULL_REQUEST_CLOSED", count: 1 }],
	occurrences: [],
	hasLinkedWork: false,
	lastOccurredAt: new Date(2026, 8, 26, 10),
	people: [person("ada", "Ada Lovelace")],
};

const scope = {
	timeZone: "Europe/Berlin",
	coverage: { completeRepositories: 2, totalRepositories: 2 },
};

const NOTES =
	"<p>1 item. Days are in Europe/Berlin time.<br>Only repositories that you may read are included.</p>";

describe("workLogMarkdown", () => {
	it("writes one linked line per piece of work, with what happened on it in words", () => {
		const { text, count } = workLogMarkdown([reviewed, gone], {
			title: "Reviews, 21–27 September 2026",

			people: false,
			...scope,
		});
		expect(text).toBe(
			[
				"## Reviews, 21–27 September 2026",
				"",
				"2 items. Days are in Europe/Berlin time.",
				"Only repositories that you may read are included.",
				"",
				"- [Group the timeline by work #123 · hephaestus-build/Hephaestus · GitHub](https://github.com/hephaestus-build/Hephaestus/pull/123) · approved, 3 comments on code",
				"- A piece of work that is no longer available · closed",
			].join("\n"),
		);
		expect(count).toBe(2);
	});

	it("says when the history of a repository is not complete yet", () => {
		const { text, html } = workLogMarkdown([reviewed], {
			title: "Activity",

			people: false,
			...scope,
			coverage: { completeRepositories: 1, totalRepositories: 2 },
		});
		const missing =
			"The history of 1 of 2 repositories is not complete yet, so work can be missing.";
		expect(text).toContain(missing);
		expect(html).toContain(missing);
	});

	it("keeps the native label, source and destination of each item in a mixed timeline", () => {
		const mergeRequest = exampleReference({
			kind: "scm.pull_request",
			provider: "GITLAB",
			host: "gitlab.example",
			id: "2",
			title: "Build",
			nativeLabel: "!123",
			path: "group/repo",
			url: "https://gitlab.example/group/repo/-/merge_requests/123",
		});
		const { text, html } = workLogMarkdown(
			[
				reviewed,
				{ ...reviewed, id: "work:2", work: { ...pullRequest, id: 2, reference: mergeRequest } },
			],
			{ title: "Activity", people: true, ...scope },
		);
		for (const copy of [text, html]) {
			expect(copy).toContain(
				"Group the timeline by work #123 · hephaestus-build/Hephaestus · GitHub",
			);
			expect(copy).toContain("Build !123 · group/repo · GitLab · gitlab.example");
			expect(copy).toContain("https://gitlab.example/group/repo/-/merge_requests/123");
			expect(copy).toContain("approved, 3 comments on code · Ada Lovelace ada, Bob Brenner bob");
		}
	});

	it("withholds links when work is unavailable, removed or indistinguishable", () => {
		const references: WorkItem["reference"][] = [
			{ availability: "UNAVAILABLE" },
			{ ...reference, id: "3", availability: "REMOVED", title: "Deleted" },
			reference,
			{ ...reference, id: "2" },
		];
		const { text, html } = workLogMarkdown(
			references.map((ref, index) => ({
				...reviewed,
				id: String(index),
				work: { ...pullRequest, reference: ref },
			})),
			{ title: "Activity", people: false, ...scope },
		);
		for (const copy of [text, html]) {
			expect(copy).toContain("Work unavailable");
			expect(copy).toContain("Deleted");
			expect(copy).toContain("1 of 2");
			expect(copy).not.toContain("https://");
		}
	});

	it("escapes titles and paths in the same link", () => {
		const { text } = workLogMarkdown(
			[
				{
					...reviewed,
					work: {
						...pullRequest,
						reference: {
							...reference,
							title: "Fix [WIP] *all* ~~old~~ <script> links &amp; `code`",
							path: "my_org/my_repo",
						},
					},
				},
			],
			{ title: "Reviews · Ada_Lovelace", people: false, ...scope },
		);
		const [heading, ...rest] = text.split("\n");
		const line = rest.at(-1);
		expect(line).toBe(
			String.raw`- [Fix \[WIP\] \*all\* \~\~old\~\~ \<script\> links \&amp; \`code\` #123 · my\_org/my\_repo · GitHub](https://github.com/hephaestus-build/Hephaestus/pull/123) · approved, 3 comments on code`,
		);

		expect(heading).toBe(String.raw`## Reviews · Ada\_Lovelace`);
	});

	it("escapes a name and a title with no link as well", () => {
		const { text } = workLogMarkdown(
			[
				{ ...reviewed, people: [person("sam", "Sam *Star* O_Neil")] },
				{
					...reviewed,
					id: "work:2",
					work: {
						...pullRequest,
						reference: { ...reference, id: "2", url: undefined, title: "Fix *all*" },
					},
				},
			],
			{ title: "Activity", people: true, ...scope },
		);
		const [linked, unlinked] = text.split("\n").slice(-2);
		expect(linked).toContain(String.raw`· Sam \*Star\* O\_Neil`);
		expect(unlinked).toMatch(/^- Fix \\\*all\\\* #123 · /u);
	});

	it("leaves an ampersand that starts no entity alone", () => {
		const { text } = workLogMarkdown(
			[
				{
					...reviewed,
					work: { ...pullRequest, reference: { ...reference, title: "Search & replace" } },
				},
			],
			{ title: "Activity", people: false, ...scope },
		);
		expect(text).toContain("[Search & replace #123");
	});

	it("escapes everything a title or an address could inject into the HTML", () => {
		const { html } = workLogMarkdown(
			[
				{
					...reviewed,
					work: {
						...pullRequest,
						reference: {
							...reference,
							title: `<img src=x onerror="alert(1)"> & 'more'`,
							url: `https://example.com/"><script>alert(1)</script>`,
						},
					},
				},
			],
			{ title: "<b>Team</b>", people: false, ...scope },
		);
		expect(html).toBe(
			[
				"<h2>&lt;b&gt;Team&lt;/b&gt;</h2>",
				NOTES,
				'<ul><li><a href="https://example.com/%22%3E%3Cscript%3Ealert(1)%3C/script%3E">',
				"&lt;img src=x onerror=&quot;alert(1)&quot;&gt; &amp; &#39;more&#39; #123 · hephaestus-build/Hephaestus · GitHub</a>",
				" · approved, 3 comments on code</li></ul>",
			].join(""),
		);
	});

	it("writes the same list as HTML for a rich paste", () => {
		const { html } = workLogMarkdown([gone], {
			title: "Activity",

			people: false,
			...scope,
		});
		expect(html).toBe(
			`<h2>Activity</h2>${NOTES}<ul><li>A piece of work that is no longer available · closed</li></ul>`,
		);
	});

	it("counts a repeated lifecycle event in words", () => {
		const { text } = workLogMarkdown(
			[{ ...reviewed, actions: [{ kind: "REVIEW_COMMENTED", count: 2 }] }],
			{ title: "Activity", people: false, ...scope },
		);
		expect(text).toContain("· commented 2 times");
	});
});

describe("workLogTitle", () => {
	it("names the category and whose work it is, leaving out what is not there", () => {
		expect(workLogTitle("Reviews", "Ada Lovelace")).toBe("Reviews · Ada Lovelace");
		expect(workLogTitle(undefined, "Platform / Payments")).toBe("Platform / Payments");
		expect(workLogTitle("Activity")).toBe("Activity");
	});
});

it("keeps the page limit and omissions in rich text without copying excerpts or unavailable items", () => {
	const [thread] = atlasWeek.sourceItems;
	assert(thread);
	const page = {
		content: [
			{
				...thread,
				omitted: 1,
				occurrences: thread.occurrences.map((event) => ({ ...event, text: "Private reply" })),
			},
			{
				...thread,
				reference: { ...thread.reference, availability: "REMOVED", title: "Withdrawn" },
			},
		],
		nextCursor: "secret-cursor",
	};
	const { text, html } = sourceActivityMarkdown(page, {
		title: "Team",
		people: true,
		timeZone: "UTC",
	});
	for (const format of [text, html]) {
		expect(format).toContain("1 item from the first 50 items");
		expect(format).toContain("1 event omitted");
		expect(format).toContain("2 replies");
		expect(format.match(/Sam Reed/gu)).toHaveLength(1);
		expect(format).not.toMatch(/Private reply|Withdrawn|secret-cursor/u);
	}
});
