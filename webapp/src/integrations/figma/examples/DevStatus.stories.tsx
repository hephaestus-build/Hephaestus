import preview from "#.storybook/preview";
import { caption } from "@/integrations/figma/foundations/caption";
import { DevStatus } from "./Design";

const meta = preview.meta({
	component: DevStatus,
	parameters: { layout: "padded" },
	decorators: [caption("DevStatus")],
	args: { handoff: { status: "READY_FOR_DEV", changed: true } },
});
export const Default = meta.story({});
export const NoStatus = meta.story({ args: { handoff: { status: "NONE" } } });
export const Ready = meta.story({ args: { handoff: { status: "READY_FOR_DEV" } } });
export const Completed = meta.story({ args: { handoff: { status: "COMPLETED" } } });
export const ChangedAfterCompletion = meta.story({
	args: { handoff: { status: "COMPLETED", changed: true, note: "Download size changed." } },
});
export const Compact = meta.story({ args: { register: "compact" } });
export const Narrow = meta.story({ globals: { viewport: { value: "reflow" }, theme: "dark" } });
