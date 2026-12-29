import preview from "#.storybook/preview";

import { partDocs, sampleSurface } from "@/integrations/slack/foundations/Lifecycle/notes";
import { External } from "./External";

const meta = preview.meta({
	component: External,
	args: { organization: "Ridge Transit" },
	decorators: [sampleSurface],
	parameters: { layout: "padded", docs: partDocs("External") },
});
export const Default = meta.story();

export const Unnamed = meta.story({ args: { organization: true } });
export const Reflow = meta.story({ globals: { viewport: { value: "reflow" } } });
