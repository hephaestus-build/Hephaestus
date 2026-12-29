import preview from "#.storybook/preview";
import * as x from "@/integrations/slack/foundations/Lifecycle/examples";
import { SlackComposer } from "./Composer";

import { partDocs, sampleSurface } from "@/integrations/slack/foundations/Lifecycle/notes";

const meta = preview.meta({
	component: SlackComposer,
	args: { draft: { kind: "reply", broadcast: false, channel: "maps" } },
	decorators: [sampleSurface],
	parameters: { layout: "padded", docs: partDocs("Composer") },
});
export const Default = meta.story();
export const Channel = meta.story({ args: { draft: { kind: "message", channel: "maps" } } });
export const Focused = meta.story({
	args: { focused: true, draft: { kind: "message", channel: "maps" } },
});
export const Writing = meta.story({
	args: { focused: true, draft: { kind: "message", channel: "maps", text: x.original } },
});
export const Draft = meta.story({
	args: { draft: { kind: "draft", channel: "maps", text: x.original } },
});
export const Scheduled = meta.story({
	args: {
		draft: { kind: "scheduled", channel: "maps", text: x.original, when: "tomorrow at 9:00 AM" },
	},
});
export const Broadcast = meta.story({
	args: { draft: { kind: "reply", channel: "maps", broadcast: true, text: x.fix } },
});
export const Compact = meta.story({ args: { register: "compact" } });
export const Reflow = meta.story({ globals: { viewport: { value: "reflow" } } });
