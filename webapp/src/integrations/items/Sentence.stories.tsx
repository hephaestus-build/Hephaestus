import { expect } from "storybook/test";
import preview from "#.storybook/preview";
import { expectNoPageOverflow } from "@/stories/reflow";
import { activity, group, mention, sentence, waitingFor, writeSentence } from "./phrasing";
import { Sentence } from "./sentence";
import {
	articleRef,
	pendingCheck,
	openPull,
	merge,
	mirror,
	pull,
	related,
	sam,
} from "./token-examples";

const meta = preview.meta({
	component: Sentence,
	parameters: { layout: "padded" },
	args: { parts: activity(sam, { code: "APPROVED", name: "approved" }, merge) },
	render: (args) => (
		<div className="mx-auto grid max-w-lg gap-3 text-sm">
			<div>
				<Sentence {...args} />
			</div>
			<output className="wrap-anywhere text-muted-foreground">{writeSentence(args.parts)}</output>
		</div>
	),
});

/** Use the same parts for the visible activity and its text export. */
export const Default = meta.story();
export const WaitingForChecks = meta.story({
	args: {
		parts: waitingFor([pendingCheck, { ...pendingCheck, id: "sync", title: "Sync" }], openPull),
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
