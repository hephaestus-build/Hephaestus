import preview from "#.storybook/preview";
import { app } from "@/integrations/slack/foundations/Lifecycle/examples";

import { partDocs, sampleSurface } from "@/integrations/slack/foundations/Lifecycle/notes";
import { ReportModal } from "./ReportModal";

const meta = preview.meta({
	component: ReportModal,
	args: { app, phase: "writing" },
	decorators: [sampleSurface],
	parameters: { layout: "padded", docs: partDocs("ReportModal") },
});
export const Default = meta.story();
export const Invalid = meta.story({ args: { phase: "invalid" } });
export const Discard = meta.story({ args: { phase: "discard" } });
export const Sending = meta.story({ args: { phase: "sending" } });
export const Sent = meta.story({ args: { phase: "sent" } });
export const Compact = meta.story({ args: { register: "compact" } });
export const Reflow = meta.story({ globals: { viewport: { value: "reflow" } } });
