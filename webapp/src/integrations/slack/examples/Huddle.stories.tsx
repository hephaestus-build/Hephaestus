import preview from "#.storybook/preview";
import * as x from "@/integrations/slack/foundations/Lifecycle/examples";
import * as q from "@/integrations/slack/foundations/Lifecycle/showcase";
import { SlackHuddle } from "./Huddle";
import { HuddleRow } from "./HuddleRow";

import { partDocs, sampleSurface } from "@/integrations/slack/foundations/Lifecycle/notes";

const meta = preview.meta({
	component: SlackHuddle,
	subcomponents: { HuddleRow },
	args: { huddle: x.live },
	decorators: [sampleSurface],
	parameters: { layout: "padded", docs: partDocs("Huddle") },
});
export const Default = meta.story();
export const AudioOnly = meta.story({
	args: {
		huddle: { ...x.live, members: x.live.members.map(({ person, mic }) => ({ person, mic })) },
	},
});
export const Ended = meta.story({ args: { huddle: x.ended } });
export const Compact = meta.story({ args: { register: "compact" } });
export const Reflow = meta.story({ globals: { viewport: { value: "reflow" } } });

export const History = meta.story({ render: () => <HuddleRow record={q.meetings[0]} /> });
export const Missed = meta.story({ render: () => <HuddleRow record={q.meetings[1]} /> });
export const HistoryReflow = meta.story({
	...History.input,
	globals: { viewport: { value: "reflow" } },
});
