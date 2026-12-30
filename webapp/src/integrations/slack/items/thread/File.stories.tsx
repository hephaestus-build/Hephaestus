import preview from "#.storybook/preview";
import * as x from "@/integrations/slack/foundations/Lifecycle/examples";
import { SlackFile } from "./File";

import { partDocs, sampleSurface } from "@/integrations/slack/foundations/Lifecycle/notes";

const meta = preview.meta({
	component: SlackFile,
	args: { item: x.clip },
	decorators: [sampleSurface],
	parameters: { layout: "padded", docs: partDocs("File") },
});
export const Default = meta.story();
export const Audio = meta.story({ args: { item: x.audio } });
export const Snippet = meta.story({ args: { item: x.snippet } });
export const Download = meta.story({
	args: { item: { kind: "file", name: "river-map.pdf", size: "2 MB", type: "PDF" } },
});
export const Canvas = meta.story({
	args: { item: { kind: "canvas", name: x.canvas.title, excerpt: x.canvas.text } },
});
export const Unfurl = meta.story({
	args: {
		item: {
			kind: "link",
			site: "Riverline",
			title: "River route",
			description: "Quarry, Mill, Pier and Ridge",
		},
	},
});
export const Compact = meta.story({ args: { register: "compact" } });
export const Reflow = meta.story({ globals: { viewport: { value: "reflow" } } });
