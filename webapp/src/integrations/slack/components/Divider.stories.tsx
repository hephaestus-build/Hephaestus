import preview from "#.storybook/preview";

import { partDocs, sampleSurface } from "@/integrations/slack/foundations/Lifecycle/notes";
import { Divider } from "./Divider";

const meta = preview.meta({
	component: Divider,
	args: { day: "Thursday, November 12th" },
	decorators: [sampleSurface],
	parameters: { layout: "padded", docs: partDocs("Divider") },
});
export const Default = meta.story();
export const Today = meta.story({ args: { day: "Today" } });
export const Unread = meta.story({ args: { day: undefined } });
export const Reflow = meta.story({ globals: { viewport: { value: "reflow" } } });
