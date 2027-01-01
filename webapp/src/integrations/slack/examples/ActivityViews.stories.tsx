import preview from "#.storybook/preview";

import { partDocs, sampleSurface } from "@/integrations/slack/foundations/Lifecycle/notes";
import { ActivityViews } from "./ActivityViews";

const meta = preview.meta({
	component: ActivityViews,
	args: { unread: 3 },
	decorators: [sampleSurface],
	parameters: { layout: "padded", docs: partDocs("ActivityViews") },
});
export const Default = meta.story();
export const Dense = meta.story({ args: { dense: true } });
export const DirectMessages = meta.story({ args: { view: "DMs" } });
export const Custom = meta.story({ args: { view: "Mentions" } });
export const Clear = meta.story({ args: { unread: 0 } });
export const Reflow = meta.story({ globals: { viewport: { value: "reflow" } } });

export const SomeSelected = meta.story({
	args: { dense: true, selection: { count: 3, total: 6 } },
});
export const AllSelected = meta.story({ args: { dense: true, selection: { count: 6, total: 6 } } });
