import { describe, expect, expectTypeOf, it } from "vitest";
import type { ProviderReference } from "@/domain/items/item-reference";
import { thread } from "@/stories/integrations/examples";
import {
	describeRef,
	emptyScope,
	isNumbered,
	nativeText,
	referenceScope,
	refLevels,
	refProps,
	refText,
	supportsLevel,
	type RefProps,
} from "./ladder";
import {
	apiPull,
	articleRef,
	check,
	facts,
	merge,
	mirror,
	pull,
	sam,
	unavailable,
} from "./token-fixtures";

const pullLabel = (host: string) =>
	refText({ ...pull, origin: { ...pull.origin, host } }, "placed");

describe("reference levels", () => {
	it("keeps a self-hosted site and omits the public host only for its own tool", () => {
		expect(
			refText({ ...thread, origin: { ...thread.origin, host: "slack.com" } }, "placed"),
		).not.toContain("slack.com");
		expect(
			refText({ ...thread, origin: { ...thread.origin, host: "atlas.slack.com" } }, "placed"),
		).toContain("atlas.slack.com");
		expect(pullLabel("github.com")).toBe("Save the last stop #18 · atlas/web · GitHub");
		expect(pullLabel("gitlab.com")).toContain("GitHub · gitlab.com");
		expect(pullLabel("git.example.org")).toContain("GitHub · git.example.org");
		expect(pullLabel("github.com:8043")).toContain("github.com:8043");
		expect(refText({ ...merge, origin: { ...merge.origin, host: "gitlab.com" } }, "placed")).toBe(
			"Keep the route after a reload !18 · atlas/web · GitLab",
		);
	});
	it("names the tool only once when it is also the connection title", () => {
		const to = {
			availability: "AVAILABLE",
			id: "4",
			origin: merge.origin,
			kind: "connection",
			title: "GitLab",
			noun: { one: "connection", many: "connections" },
		} satisfies ProviderReference;
		expect(refText(to, "placed")).toBe("GitLab · code.example.org");
	});
	it("ties a number and evidence to the corresponding facts at the call site", () => {
		expectTypeOf<{ to: typeof pull; level: "number" }>().toExtend<RefProps>();
		expectTypeOf<{ to: typeof articleRef; level: "number" }>().not.toExtend<RefProps>();
		expectTypeOf<{ to: typeof merge; level: "evidence" }>().not.toExtend<RefProps>();
		expectTypeOf<{
			to: typeof unavailable;
			level: "evidence";
			facts: typeof facts;
		}>().not.toExtend<RefProps>();
		expect(refLevels.filter((level) => supportsLevel(articleRef, level))).toStrictEqual([
			"mark",
			"short",
			"named",
			"placed",
			"rich",
			"preview",
		]);
		expect(
			refProps(articleRef, "evidence", { evidence: { kind: "passage", text: "   " } }),
		).toBeUndefined();
		expect(refProps(pull, "evidence", facts)?.facts?.evidence).toStrictEqual(facts.evidence);
	});

	it.each(["", "#", "18", "18.0", " !18", "! 18", "!18 ", "#maps", "@ari", "abcd123", "A#18"])(
		"does not turn %j into a number",
		(nativeLabel) => {
			expect(isNumbered({ ...merge, nativeLabel })).toBe(false);
		},
	);

	it("keeps numbers opaque, including digits outside the JavaScript integer range", () => {
		const huge = { ...pull, nativeLabel: "#90071992547409931234" };
		expect(refText(huge, "number")).toBe("#90071992547409931234");
		expect(nativeText(huge)).toBe("atlas/web#90071992547409931234");
		expect(refText(merge, "short")).toBe("web!18");
		expect(refText(pull, "named")).toBe("Save the last stop #18");
		expect(refText(merge, "placed")).toBe(
			"Keep the route after a reload !18 · atlas/web · GitLab · code.example.org",
		);
	});

	it("keeps the descriptor's words for an unregistered tool, state and kind", () => {
		const page = { ...articleRef, kind: "paper.leaf", noun: { one: "leaf", many: "leaves" } };
		expect(refText(page, "rich")).toBe(
			"Whose names appear on a map? · Field notes / Interviews · Quillroom · seminar.example.org · Open to edits",
		);
		expect(refText({ ...page, title: undefined, path: undefined })).toBe("Leaf");
		expect(
			refText({ ...page, title: undefined, path: undefined, noun: { one: "work", many: "work" } }),
		).toBe("Work");
	});

	it("keeps checks separate from the observed lifecycle, role, labels and evidence", () => {
		expect(refText(pull, "rich", facts)).toBe(
			"Save the last stop #18 · atlas/web · GitHub · git.example.org · Merged · Reviewer Sam · Phone layout · Passed · Map",
		);
		expect(refText(pull, "evidence", facts)).toBe(
			"Save the last stop #18 · atlas/web · GitHub · git.example.org · src/route.ts · Line 17 · + return route.stops.at(-1)",
		);
		expect(
			refText({ ...pull, state: undefined }, "rich", { checks: [{ ...check, state: undefined }] }),
		).toBe("Save the last stop #18 · atlas/web · GitHub · git.example.org · Phone layout");
	});

	it("places an untitled message without turning the channel into a number", () => {
		const message = {
			...articleRef,
			title: undefined,
			path: undefined,
			kind: "chat.message",
			noun: { one: "message", many: "messages" },
			place: {
				...articleRef,
				kind: "chat.channel",
				id: "river",
				title: undefined,
				path: undefined,
				nativeLabel: "#river",
			},
		};
		expect(refText({ ...message.place, nativeLabel: undefined, title: "river" }, "named")).toBe(
			"#river",
		);
		expect(refText(message.place, "named")).toBe("#river");
		expect(refText(message, "short")).toBe("Message in #river");
		expect(refText(message, "named")).toBe("Message in #river");
		expect(supportsLevel(message, "number")).toBe(false);
		expect(nativeText(message)).toBe(articleRef.url);
	});

	it("copies native text and never derives a hash or login from the ID", () => {
		const commit = { ...articleRef, kind: "scm.commit", nativeLabel: "2cdf899" };
		expect(nativeText(commit)).toBe("2cdf899");
		expect(refText(commit)).toBe("2cdf899");
		expect(refText({ ...sam, nativeLabel: "@river" })).toBe("@river");
		expect(refText({ ...sam, nativeLabel: "@river" }, "named")).toBe("Sam @river");
	});
});

describe("ambiguity in one workspace", () => {
	it("adds only the missing qualifier, including a peer outside the visible limit", () => {
		const west = { ...pull, id: "west", place: { ...pull.place, nativeLabel: "west/web" } };
		expect(refText(pull, "number", undefined, [pull, apiPull])).toBe("web#18");
		expect(refText(pull, "number", undefined, [pull, west])).toBe("atlas/web#18");
		expect(refText(merge, "short", undefined, [merge, mirror])).toBe(
			"atlas/web!18 · code.example.org",
		);
		expect(refText(mirror, "short", undefined, [merge, mirror])).toBe(
			"atlas/web!18 · research.example.org",
		);
		expect(refText(pull, "number", undefined, [pull, merge])).toBe("#18");
	});

	it("escalates identical marks but never treats another copy of the same identity as a collision", () => {
		expect(refText(pull, "mark", undefined, [pull, apiPull])).toBe("web#18");
		expect(refText(pull, "mark", undefined, [pull, { ...pull }])).toContain(
			"Pull request · Merged",
		);
		expect(refText(merge, "number", undefined, [merge, { ...merge, title: "Previous name" }])).toBe(
			"!18",
		);
	});

	it("keeps different connections and kinds separate when every public spelling matches", () => {
		const second = { ...merge, origin: { ...merge.origin, sourceKey: "private-key" } };
		const third = { ...merge, kind: "legacy.kind" };
		const scope = referenceScope([merge, second, third]);
		const a = describeRef(merge, "number", scope);
		const b = describeRef(second, "number", scope);
		expect(a.text).toBe(
			"Keep the route after a reload !18 · atlas/web · GitLab · code.example.org · 1 of 3",
		);
		expect(b.text).toContain("2 of 3");
		expect(b.accessible).not.toContain("private-key");
		expect(a.href).toBeUndefined();
		expect(b.active).toBe(false);
	});

	it("disambiguates a repeated login across hosts", () => {
		const one = { ...sam, nativeLabel: "@sam" };
		const other = { ...one, origin: mirror.origin };
		expect(refText(one, "short", undefined, [one, other])).toBe("@sam · code.example.org");
	});
});

describe("availability", () => {
	it("does not reuse a denied reference or a denied place, even if stale fields survive", () => {
		const denied = { ...pull, ...unavailable };
		for (const level of refLevels) {
			expect(refText(denied, level, facts)).toBe("Work unavailable");
			expect(refText("loading", level, facts)).toBe("Loading…");
		}
		expect(refText({ ...pull, path: "old/path", place: denied }, "placed")).toBe(
			"Save the last stop #18 · GitHub · git.example.org",
		);
		expect(refText(pull, "number", undefined, [pull, denied])).toBe("#18");
	});

	it("keeps removed history without a live action, an old state, or an active check", () => {
		const removed = { ...pull, availability: "REMOVED" } satisfies ProviderReference;
		const ref = describeRef(removed, "mark", emptyScope);
		expect(ref.href).toBeUndefined();
		expect(supportsLevel(removed, "evidence", facts)).toBe(false);
		expect(refText(removed, "evidence", facts)).toBe("Excerpt unavailable");
		expect(ref.text).toBe("#18 · Removed");
		expect(refText(removed, "rich", { checks: [check] })).toBe(
			"Save the last stop #18 · atlas/web · GitHub · git.example.org · Removed",
		);
	});

	it("uses confirmed moves, renames and disconnection without guessing from a URL", () => {
		const renamed = {
			...pull,
			traits: [
				{ code: "MOVED", name: "Moved" },
				{ code: "RENAMED", name: "Renamed" },
			],
		};
		expect(refText(renamed)).toBe("web#18 · Moved · Renamed");
		const disconnected = { ...pull, traits: [{ code: "DISCONNECTED", name: "Disconnected" }] };
		expect(describeRef(disconnected, "number", emptyScope).href).toBeUndefined();
		expect(refText(disconnected, "number")).toBe("#18 · Disconnected");
	});

	it.each([
		undefined,
		"",
		"not a link",
		"http://git.example.org/a",
		"javascript:void(0)",
		"https://user@code.example.org/a",
	])("rejects a missing or unsafe destination %j", (url) => {
		expect(describeRef({ ...pull, url }, "named", emptyScope).href).toBeUndefined();
	});
});
