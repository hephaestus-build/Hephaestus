import preview from "#.storybook/preview";

import { partDocs, sampleSurface } from "@/integrations/slack/foundations/Lifecycle/notes";
import { Quote } from "./Quote";

const meta = preview.meta({
	component: Quote,
	args: { children: "I still see them until I reopen the map." },
	decorators: [sampleSurface],
	parameters: { layout: "padded", docs: partDocs("Quote") },
});
export const Default = meta.story();
export const Multiline = meta.story({
	args: { children: "Four stops before the reload.\nNo stops afterwards." },
});
export const Reflow = meta.story({ globals: { viewport: { value: "reflow" } } });
