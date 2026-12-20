import { describe, expect, it } from "vite-plus/test";

import { where } from "~/components/report/comment-location";
import { summarizeReport } from "~/components/report/report-summary";
import { isolated, isolatedList } from "~/lib/isolate-text";
import { couldNotAsk } from "~/shared/review-context";

const OVERRIDE = "Team\u202Egnp.exe";
const ARABIC = "فريق البحث";
const ISOLATE = /\u2068[^\u2069]*\u2069/gu;

/** The words a sentence puts around its written values: what a direction mark must not reorder. */
function wordsAround(sentence: string): string {
	return sentence.replaceAll(ISOLATE, "·");
}

describe("a sentence around written values", () => {
	it("wraps one value in first-strong isolate marks", () => {
		expect(isolated(OVERRIDE)).toBe(`\u2068${OVERRIDE}\u2069`);
	});

	it("wraps each value of a list on its own, so no value reaches its neighbour", () => {
		expect(isolatedList([OVERRIDE, ARABIC])).toBe(`\u2068${OVERRIDE}\u2069, \u2068${ARABIC}\u2069`);
	});

	it("keeps the order of the words around a team name that reverses text or is right to left", () => {
		const sentence = couldNotAsk([
			{ slug: "a", displayName: OVERRIDE },
			{ slug: "b", displayName: ARABIC },
		]);
		expect(sentence).toBe(
			`We could not ask \u2068${OVERRIDE}\u2069, \u2068${ARABIC}\u2069 about this work.`,
		);
		expect(wordsAround(sentence)).toBe("We could not ask ·, · about this work.");
	});

	it("keeps the order of the words in the report's one line", () => {
		const unavailable = [
			{ slug: "a", displayName: OVERRIDE },
			{ slug: "b", displayName: ARABIC },
		];
		const { text } = summarizeReport({
			state: {
				status: "choose-workspace",
				instanceHost: "hephaestus.test",
				workLabel: "org/repo #1",
				candidates: [{ slug: "c", displayName: "Team" }],
				unavailable,
			},
			activity: undefined,
		});
		expect(wordsAround(text)).toBe("Could not ask ·, · · choose a workspace");
		expect(text).toContain(`\u2068${OVERRIDE}\u2069, \u2068${ARABIC}\u2069`);
	});

	it("keeps the line numbers after a file name that reverses text", () => {
		const comment = { kind: "LINE_NOTE", path: "src/\u202Egnp.js", startLine: 12, endLine: 18 };
		const place = where({ ...comment, practices: [], postedAt: "2026-09-26T12:00:00Z" }, false);
		expect(place).toBe("\u2068src/\u202Egnp.js\u2069:12–18");
		expect(wordsAround(place)).toBe("·:12–18");
		const short = where({ ...comment, practices: [], postedAt: "2026-09-26T12:00:00Z" }, true);
		expect(short).toBe("\u2068\u202Egnp.js\u2069:12–18");
	});

	it("drops an end mark that closes nothing, so an override after it stays inside", () => {
		expect(isolated("x\u2069\u202ERetro board")).toBe("\u2068x\u202ERetro board\u2069");
	});

	it("closes an isolate that the text leaves open", () => {
		expect(isolated("x\u2067Retro board")).toBe("\u2068x\u2067Retro board\u2069\u2069");
	});

	it("keeps an isolate that the text opens and closes itself", () => {
		expect(isolated("a\u2066b\u2069c\u2069")).toBe("\u2068a\u2066b\u2069c\u2069");
	});

	it.each([
		["line feed", "\n"],
		["carriage return", "\r"],
		["file separator", "\u001C"],
		["group separator", "\u001D"],
		["record separator", "\u001E"],
		["next line", "\u0085"],
		["paragraph separator", "\u2029"],
		["tab", "\t"],
		["line tabulation", "\u000B"],
		["unit separator", "\u001F"],
	])("turns a %s, which acts outside the isolate, into a space", (_name, lineBreak) => {
		expect(isolated(`x${lineBreak}\u202ERetro board`)).toBe("\u2068x \u202ERetro board\u2069");
	});

	it("builds the same list from values that hold an end mark, a line break or a tab", () => {
		expect(isolatedList(["x\u2069\u202EOne", "Two\nThree\tFour"])).toBe(
			"\u2068x\u202EOne\u2069, \u2068Two Three Four\u2069",
		);
	});

	it("isolates no word that Hephaestus wrote", () => {
		const summary = where(
			{ kind: "SUMMARY", practices: [], postedAt: "2026-09-26T12:00:00Z" },
			false,
		);
		expect(summary).toBe("Summary comment");
	});
});
