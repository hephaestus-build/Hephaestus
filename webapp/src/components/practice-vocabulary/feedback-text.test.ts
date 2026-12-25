import { describe, expect, it } from "vitest";

import type { ItemRef } from "@/api/types.gen";

import { count, linkWork, list, text } from "./feedback-text";

const pullRequest = (n: number): ItemRef => ({
	id: String(n),
	kind: "scm.pull_request",
	label: `#${n}`,
	url: `https://github.example/pr/${n}`,
	container: "ls1intum/Hephaestus",
	provider: "GITHUB",
});

describe("linkWork", () => {
	it("links the work the card knows and leaves a number it does not as words", () => {
		const known = [pullRequest(6), pullRequest(7), pullRequest(8)];
		expect(linkWork("#6 and #7 list the files touched; #99 is elsewhere.", known)).toStrictEqual([
			{ type: "work", ref: pullRequest(6) },
			{ type: "text", text: " and " },
			{ type: "work", ref: pullRequest(7) },
			{ type: "text", text: " list the files touched; #99 is elsewhere." },
		]);
	});

	it("links a merge request named with either sigil, in the provider's own label", () => {
		const mergeRequest = { ...pullRequest(21), label: "!21" };
		expect(linkWork("In #21 and !21 the fix rode along.", [mergeRequest])).toStrictEqual([
			{ type: "text", text: "In " },
			{ type: "work", ref: mergeRequest },
			{ type: "text", text: " and " },
			{ type: "work", ref: mergeRequest },
			{ type: "text", text: " the fix rode along." },
		]);
	});

	it("keeps an issue and a merge request that share a number apart by their sigil", () => {
		const issue = { ...pullRequest(21), id: "issue-21", kind: "scm.issue", label: "#21" };
		const mergeRequest = { ...pullRequest(21), id: "mr-21", label: "!21" };
		expect(linkWork("#21 says what !21 does.", [issue, mergeRequest])).toStrictEqual([
			{ type: "work", ref: issue },
			{ type: "text", text: " says what " },
			{ type: "work", ref: mergeRequest },
			{ type: "text", text: " does." },
		]);
	});

	it("leaves a number two known pieces carry as words when no label matches it", () => {
		const known = [
			{ ...pullRequest(21), id: "server-21", label: "!21" },
			{ ...pullRequest(21), id: "webapp-21", label: "!21" },
		];
		expect(linkWork("In #21 the fix rode along.", known)).toStrictEqual([
			{ type: "text", text: "In #21 the fix rode along." },
		]);
	});

	describe.each([
		{ provider: "GITHUB", kind: "scm.pull_request", sigil: "#" },
		{ provider: "GITLAB", kind: "scm.pull_request", sigil: "!" },
	] as const)("with works of two repositories on $provider", ({ provider, kind, sigil }) => {
		const piece = (container: string, number: number): ItemRef => ({
			id: `${container} ${number}`,
			kind,
			label: `${sigil}${number}`,
			url: `https://provider.example/${container}/${number}`,
			container,
			provider,
		});
		const server = piece("group/server", 12);
		const webapp = piece("group/webapp", 12);

		it("leaves a label that two known works share as words", () => {
			const body = `See ${sigil}12.`;
			expect(linkWork(body, [server, webapp])).toStrictEqual([text(body)]);
		});

		it("links a label that only one known work has, also when that work is known twice", () => {
			expect(linkWork(`See ${sigil}12.`, [server, { ...server }])).toStrictEqual([
				text("See "),
				{ type: "work", ref: server },
				text("."),
			]);
		});

		it("links a full name to the work of that repository", () => {
			expect(linkWork(`See Group/server${sigil}12.`, [server, webapp])).toStrictEqual([
				text("See Group/server"),
				{ type: "work", ref: server },
				text("."),
			]);
		});

		it.each(["group/other", "other", "my-group/server", "group/server/sub"])(
			"leaves the label after %s, which is no known repository, as words",
			(name) => {
				const body = `See ${name}${sigil}12.`;
				expect(linkWork(body, [server])).toStrictEqual([text(body)]);
			},
		);

		it("links both ends of a range", () => {
			const next = piece("group/server", 13);
			expect(linkWork(`${sigil}12-${sigil}13`, [server, next])).toStrictEqual([
				{ type: "work", ref: server },
				text("-"),
				{ type: "work", ref: next },
			]);
		});
	});

	it("never links a merge request's label to an issue", () => {
		const issue = { ...pullRequest(21), kind: "scm.issue" };
		expect(linkWork("In !21 the fix rode along.", [issue])).toStrictEqual([
			text("In !21 the fix rode along."),
		]);
	});

	it("keeps a run with no reference as one piece of text", () => {
		expect(linkWork("Just a note.", [pullRequest(6)])).toStrictEqual([
			{ type: "text", text: "Just a note." },
		]);
	});
});

describe("list", () => {
	it.each([
		["one item stands alone", ["A"], ["A"]],
		["two items are joined by and", ["A", "B"], ["A", " and ", "B"]],
		["three items take commas and a final and", ["A", "B", "C"], ["A", ", ", "B", " and ", "C"]],
	])("%s", (_name, items: string[], expected: string[]) => {
		expect(list(items.map((item) => [text(item)]))).toStrictEqual(
			expected.map((segment) => text(segment)),
		);
	});
});

describe("count", () => {
	it.each([
		[1, undefined, "one practice"],
		[9, undefined, "nine practices"],
		[10, undefined, "10 practices"],
		[3, true, "3 practices"],
	])("writes %i as the prose does", (n: number, digits: boolean | undefined, expected: string) => {
		expect(count(n, "practice", "practices", digits)).toBe(expected);
	});
});
