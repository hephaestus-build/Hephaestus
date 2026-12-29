import preview from "#.storybook/preview";
import * as q from "@/integrations/slack/foundations/Lifecycle/showcase";

import { partDocs, sampleSurface } from "@/integrations/slack/foundations/Lifecycle/notes";
import { Huddles } from "./Huddles";

const meta = preview.meta({
	component: Huddles,
	args: { records: q.meetings },
	decorators: [sampleSurface],
	parameters: { layout: "padded", docs: partDocs("Huddles") },
});
export const Default = meta.story();
export const Missed = meta.story({ args: { view: "Missed" } });
export const NoHuddles = meta.story({ args: { records: [] } });
export const Compact = meta.story({ args: { register: "compact" } });
export const Reflow = meta.story({ globals: { viewport: { value: "reflow" } } });
