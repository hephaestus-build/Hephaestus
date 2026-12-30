import preview from "#.storybook/preview";
import * as x from "@/integrations/slack/foundations/Lifecycle/examples";
import { SlackMessage } from "./Message";

import { partDocs, sampleSurface } from "@/integrations/slack/foundations/Lifecycle/notes";

const meta = preview.meta({
	component: SlackMessage,
	args: { message: x.root },
	decorators: [sampleSurface],
	parameters: { layout: "padded", docs: partDocs("Message") },
});
export const Default = meta.story();
export const Sent = meta.story({ args: { message: x.initial } });
export const Saved = meta.story({ args: { message: { ...x.root, notice: "Saved" } } });
export const Pinned = meta.story({
	args: { message: { ...x.root, notice: { pinnedBy: x.teo.name } } },
});
export const OnlyVisible = meta.story({
	args: { message: { ...x.report, notice: "Only visible to you" } },
});
export const Broadcast = meta.story({ args: { message: x.broadcast } });
export const InThread = meta.story({ args: { message: x.inThread } });
export const Removed = meta.story({ args: { message: { state: "deleted" } } });
export const NoAccess = meta.story({ args: { message: { state: "unavailable" } } });
export const Unknown = meta.story({
	args: { message: { state: "unknown", label: "Additional state" } },
});
export const Literal = meta.story({
	args: { message: { state: "sent", text: "<strong>Four stops</strong>" } },
});
export const Compact = meta.story({ args: { register: "compact" } });
export const Reflow = meta.story({ globals: { viewport: { value: "reflow" } } });
