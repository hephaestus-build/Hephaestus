import { expect } from "storybook/test";
import preview from "#.storybook/preview";
import { expectNoPageOverflow } from "@/stories/reflow";
import { group, mention, sentence, writeSentence } from "./phrasing";
import { Sentence } from "./sentence";
import { articleRef, merge, mirror, pendingCheck, pull, related, sam } from "./token-fixtures";

const meta = preview.meta({
	component: Sentence,
	parameters: { layout: "padded" },
	args: { parts: sentence(sam, "approved", mention(merge, "number"), "in", merge.place) },
	render: (args) => (
		<div className="mx-auto grid max-w-lg gap-3 text-sm">
			<div>
				<Sentence {...args} />
			</div>
			<output className="wrap-anywhere text-muted-foreground">{writeSentence(args.parts)}</output>
		</div>
	),
});

/** Use the same parts for the visible sentence and its text export. */
export const Default = meta.story();
export const WaitingForChecks = meta.story({
	args: {
		parts: sentence(
			"Waiting for",
			group([pendingCheck, { ...pendingCheck, id: "sync", title: "Sync" }], { variant: "count" }),
			"on",
			mention(merge, "number"),
		),
	},
});
export const Repeated = meta.story({
	args: { parts: sentence("Read", pull, "and cite", pull, "in “", articleRef, "”.") },
});
export const AcrossHosts = meta.story({
	args: {
		parts: sentence("Compare", mention(merge, "number"), "with", mention(mirror, "number"), "."),
		interactive: false,
	},
	globals: { viewport: { value: "reflow" } },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("status")).toHaveTextContent(
			"Compare atlas/web!18 · code.example.org with atlas/web!18 · research.example.org.",
		);
		await expectNoPageOverflow();
	},
});
export const RelatedWork = meta.story({
	args: { parts: sentence("Read", group(related, { level: "number", limit: 2 }), ".") },
});
export const Empty = meta.story({ args: { parts: [] } });
