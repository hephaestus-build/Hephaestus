import { describe, expect, it } from "vitest";
import { address } from "@/lib/external-address";
import { workNames } from "@/lib/item-kinds";
import { grammar, review, merge, pull, quillroom } from "@/stories/integrations/examples";
import { providerGrammar } from "./grammar";
import { feedbackOn, reviewOf, type Part } from "./relations";
import { mirror } from "./token-examples";

describe("provider grammar", () => {
	it("takes the name and capabilities from the exact descriptor", () => {
		const lab = grammar.kind({ provider: merge.origin.provider, kind: merge.kind });
		expect(lab.name).toStrictEqual(merge.noun);
		expect(lab.option?.events[0]?.label).toBe("Merge request opened");
		expect(grammar.kind({ kind: merge.kind }).option).toBeUndefined();
		expect(grammar.kind({ provider: "GITLAB", kind: "other.work" }).option).toBeUndefined();
	});
	it("shows a new tool only when its adapter is present", () => {
		const origin = { provider: quillroom.provider };
		expect(grammar.source(origin).mark).toBe(quillroom.mark);
		expect(providerGrammar({ kinds: [] }).source(origin).mark).toBeUndefined();
		expect(grammar.kind({ ...origin, kind: "docs.document" }).name.one).toBe("document");
		expect(grammar.kind({ ...origin, kind: "chat.thread" }).name.one).toBe("thread");
		expect(grammar.source({ provider: "constructor" }).mark).toBeUndefined();
	});
	it.each([
		"",
		"relative",
		"http://code.example.org",
		"javascript:alert(1)",
		"https://user@code.example.org",
		"not a URL",
	])("omits an unusable address %s", (url) => {
		expect(address(url)).toBeUndefined();
	});
	it("names the measured population without inventing a provider", () => {
		const lab = grammar.kind({ provider: merge.origin.provider, kind: merge.kind });
		const hub = grammar.kind({ provider: pull.origin.provider, kind: pull.kind });
		expect(workNames([lab])).toStrictEqual(merge.noun);
		expect(workNames([lab, hub]).many).toBe("code changes");
		expect(workNames([lab, grammar.kind({ kind: "chat.thread" })]).many).toBe("work");
		expect(workNames([]).one).toBe("work");
	});
});

it("requires the parent ID and source even for identical project names and numbers", () => {
	const part: Part = {
		work: merge,
		location: {
			type: "file",
			citation: { path: "route.ts", startLine: 57, endLine: 57, side: "NEW", commit: null },
		},
	};
	expect(reviewOf(review, merge)?.to).toBe(merge);
	expect(feedbackOn(review, part, "UNCHANGED")?.to).toBe(part);
	expect(reviewOf({ ...review, parentId: "elsewhere" }, merge)).toBeUndefined();
	expect(reviewOf(review, mirror)).toBeUndefined();
	expect(feedbackOn(review, { ...part, work: pull }, "UNCHANGED")).toBeUndefined();
});
