import { describe, expect, it } from "vitest";

import type { WorkItemRow } from "@/api/types.gen";
import { exampleReference } from "@/stories/integrations/test-data";

import { copyCount, workCopy } from "./work-copy";

const pull = exampleReference({
	kind: "github.pull_request",
	provider: "GITHUB",
	id: "1",
	nativeLabel: "#123",
	title: "Group the [timeline] by <b>work</b>",
	path: "acme/api",
	url: "https://github.com/acme/api/pull/123(1)",
});
const row: WorkItemRow = {
	id: "1",
	type: "github.pull_request",
	reference: pull,
	people: [
		{ role: "author", person: { key: "ada", name: "Ada Lovelace", account: pull } },
		{ role: "reviewer", person: { key: "bob", name: "Bob Brenner", account: pull } },
	],
	lastEventAt: new Date("2026-09-27T23:30:00Z"),
};

describe("workCopy", () => {
	it("writes one linked line per item, with its author and the UTC day of its last activity", () => {
		const { text, html } = workCopy(
			{ content: [row] },
			{ title: "Activity · Acme, 21–27 September 2026", people: true },
		);
		expect(text).toBe(
			[
				"## Activity · Acme, 21–27 September 2026",
				"",
				"1 item. Days are in UTC.",
				"Only work that you may read is included.",
				"",
				String.raw`- [Group the \[timeline\] by \<b\>work\</b\> #123 · acme/api · GitHub](https://github.com/acme/api/pull/123%281%29) · Ada Lovelace · last activity 27 Sept`,
			].join("\n"),
		);
		expect(html).toContain("Group the [timeline] by &lt;b&gt;work&lt;/b&gt;");
		expect(html).not.toContain("Bob Brenner");
	});

	it("names nobody in the reader's own work, and links to nothing that is gone", () => {
		const { text } = workCopy(
			{ content: [{ ...row, reference: { ...pull, availability: "REMOVED" } }] },
			{ title: "Activity", people: false },
		);
		expect(text).not.toContain("Ada Lovelace");
		expect(text).not.toContain("https://");
	});

	it("says that more work matches than the copy lists", () => {
		const copy = workCopy(
			{ content: [row, { ...row, id: "2" }], nextCursor: "next" },
			{ title: "Activity", people: false },
		);
		expect(copy.text).toContain(
			"First 2 items. Days are in UTC.\nMore work matches than this list shows.",
		);
		expect(copyCount(copy)).toBe("first 2 items");
	});
});
