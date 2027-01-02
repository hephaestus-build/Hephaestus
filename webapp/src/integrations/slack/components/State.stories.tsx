import preview from "#.storybook/preview";

import { partDocs, sampleSurface } from "@/integrations/slack/foundations/Lifecycle/notes";
import { State } from "./State";

const meta = preview.meta({
	component: State,
	args: { value: "scheduled" },
	decorators: [sampleSurface],
	parameters: { layout: "centered", docs: partDocs("State") },
});
export const Default = meta.story();
export const SentState = meta.story({ args: { value: "sent" } });
export const EditedState = meta.story({ args: { value: "edited" } });
export const DeletedState = meta.story({
	globals: { viewport: { value: "reflow" } },
	args: { value: "deleted" },
});
export const UnavailableState = meta.story({ args: { value: "unavailable" } });
export const DraftState = meta.story({ args: { value: "draft" } });
export const ThreadState = meta.story({ args: { value: "thread" } });
export const BroadcastState = meta.story({ args: { value: "broadcast" } });
export const UnknownState = meta.story({ args: { value: "unknown" } });
export const PublicState = meta.story({ args: { value: "public" } });
export const PrivateState = meta.story({ args: { value: "private" } });
export const SharedState = meta.story({ args: { value: "shared" } });
export const ArchivedState = meta.story({ args: { value: "archived" } });
export const LiveState = meta.story({ args: { value: "live" } });
export const EndedState = meta.story({ args: { value: "ended" } });
