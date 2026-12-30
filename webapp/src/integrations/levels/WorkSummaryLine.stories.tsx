import { expect, within } from "storybook/test";
import preview from "#.storybook/preview";

import { DetailStackLink } from "@/components/patterns/details/drawer/DetailStackLink";
import { InlineLink } from "@/components/ui/inline-link";

import { listLevel } from "./level-kinds";
import { WorkSummaryLine } from "./WorkSummaryLine";

const count = (query: string, words: string) => (
	<InlineLink tone="count" render={<DetailStackLink entry={listLevel(query)} />}>
		{words}
	</InlineLink>
);

const meta = preview.meta({
	component: WorkSummaryLine,
	parameters: { layout: "padded" },
	args: {
		since: "Since Friday 17:40",
		parts: [
			{ key: "changes", content: count("since=last-visit", "23 changes") },
			{ key: "waits", content: count("waits=me", "2 wait for you") },
			{ key: "oldest", content: "oldest 3 days" },
		],
	},
	argTypes: { parts: { control: false } },
});

/** A number opens exactly the items that it counted. */
export const Default = meta.story({
	play: async ({ canvas }) => {
		const numbers = within(canvas.getByRole("list", { name: "Since Friday 17:40" }));
		await expect(numbers.getByRole("link", { name: "2 wait for you" })).toHaveAttribute(
			"href",
			expect.stringContaining(`detail=list:${encodeURIComponent("waits=me")}`),
		);
	},
});

/** Nothing waits and nothing changed: the line still says what it counted from. */
export const Quiet = meta.story({
	args: { since: "This week", parts: [{ key: "none", content: "No changes" }] },
});

export const ManyParts = meta.story({
	args: {
		since: "Since 16 December",
		parts: [
			{ key: "changes", content: count("since=last-visit", "1,284 changes") },
			{ key: "merged", content: count("stage=merged", "214 merged") },
			{ key: "releases", content: count("releases", "2 releases") },
			{ key: "people", content: count("people=new", "3 new people") },
			{ key: "threads", content: count("threads=long", "6 threads with more than ten replies") },
			{ key: "documents", content: count("documents=changed", "4 documents changed") },
		],
	},
});

/** On a phone each number is a chip, and the chips scroll sideways. */
export const Phone = meta.story({
	...ManyParts.input,
	globals: { viewport: { value: "phone390" } },
	parameters: { chromatic: { viewports: [390] } },
	play: async ({ canvas }) => {
		const numbers = canvas.getByRole("list", { name: "Since 16 December" });
		await expect(numbers.scrollWidth).toBeGreaterThan(numbers.clientWidth);
		await expect(document.documentElement.scrollWidth).toBeLessThanOrEqual(window.innerWidth);
	},
});
