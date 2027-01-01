import preview from "#.storybook/preview";

import { partDocs, sampleSurface } from "@/integrations/slack/foundations/Lifecycle/notes";
import { MessageActions } from "./MessageActions";

const meta = preview.meta({
	component: MessageActions,
	args: { system: false },
	decorators: [sampleSurface],
	parameters: { layout: "padded", docs: partDocs("MessageActions") },
});
export const Default = meta.story();
export const System = meta.story({ args: { system: true } });
export const Reflow = meta.story({ globals: { viewport: { value: "reflow" } } });
