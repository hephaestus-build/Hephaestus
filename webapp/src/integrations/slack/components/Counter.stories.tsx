import preview from "#.storybook/preview";

import { partDocs, sampleSurface } from "@/integrations/slack/foundations/Lifecycle/notes";
import { Counter } from "./Counter";

const meta = preview.meta({
	component: Counter,
	args: { count: 3 },
	decorators: [sampleSurface],
	parameters: { layout: "centered", docs: partDocs("Counter") },
});
export const Default = meta.story();
export const Unread = meta.story({ args: { kind: "unread", count: 12 } });
export const Many = meta.story({
	globals: { viewport: { value: "reflow" } },
	args: { count: 1234 },
});
export const None = meta.story({ args: { count: 0 } });
