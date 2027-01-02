import { describe, expect, it } from "vitest";
import { workNames } from "@/domain/items/item-kinds";
import { isVisibleReference } from "@/domain/navigation/reference-visibility";
import { address } from "@/lib/external-address";
import { grammar, merge, pull, quillroom } from "@/stories/integrations/examples";
import { providerGrammar } from "./grammar";
import { presentation } from "./presentation";

describe("provider grammar", () => {
	it("takes the name and capabilities from the exact descriptor", () => {
		const lab = grammar.kind({ provider: merge.origin.provider, kind: merge.kind });
		expect(lab.name).toStrictEqual(merge.noun);
		expect(lab.option?.events[0]?.label).toBe("Merge request opened");
		expect(grammar.kind({ kind: merge.kind }).option).toBeUndefined();
		expect(grammar.kind({ provider: "GITLAB", kind: "other.work" }).option).toBeUndefined();
	});
	it.each([pull, merge])("names $origin.provider work without inferring access", (item) => {
		const read = providerGrammar({ kinds: [] });
		const kind = read.kind({ provider: item.origin.provider, kind: item.kind });
		expect(kind.name).toStrictEqual(item.noun);
		expect(kind.option).toBeUndefined();
	});
	it("shows a new tool only when its adapter is present", () => {
		const origin = { provider: quillroom.provider };
		expect(grammar.source(origin).mark).toBe(quillroom.mark);
		expect(providerGrammar({ kinds: [] }).source(origin).mark).toBeUndefined();
		expect(grammar.kind({ ...origin, kind: "outline.document" }).name.one).toBe("document");
		expect(grammar.kind({ ...origin, kind: "quillroom.thread" }).name.one).toBe("thread");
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
		expect(workNames([lab, hub]).many).toBe("work");
		expect(workNames([lab, grammar.kind({ kind: "slack.thread" })]).many).toBe("work");
		expect(workNames([]).one).toBe("work");
	});
});

it("uses the connected tool's mark and keeps an unknown state neutral", () => {
	const source = { ...merge, state: undefined, kind: "tool" };
	const known = presentation(source);
	expect(known.mark).toBeDefined();
	expect(known.icon).toBe(known.mark);
	expect(known.ink).toBe("text-foreground");
	const unknown = presentation({
		...source,
		state: { code: "FUTURE", name: "Waiting for a permit" },
	});
	expect(unknown.label).toBe("Waiting for a permit");
	expect(unknown.icon).not.toBe(known.icon);
});
it("withholds even a named item if the availability code is unknown", () => {
	expect(isVisibleReference({ ...pull, availability: "FUTURE" })).toBe(false);
	expect(isVisibleReference({ availability: "AVAILABLE" })).toBe(false);
});
