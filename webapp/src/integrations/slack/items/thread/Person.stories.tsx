import preview from "#.storybook/preview";
import * as x from "@/integrations/slack/foundations/fixtures";
import { SlackPerson } from "./Person";

import { slackSurface } from "@/stories/integrations/slack-surface";

const meta = preview.meta({
	component: SlackPerson,
	args: {
		person: {
			...x.nori,
			role: "Member",
			presence: "Away",
			status: { emoji: "🌴", text: "On vacation" },
			localTime: "9:08 AM",
		},
	},
	decorators: [slackSurface],
	parameters: { layout: "padded" },
});
export const Default = meta.story();
export const Guest = meta.story({ args: { person: { ...x.teo, role: "Single-Channel Guest" } } });
export const Partner = meta.story({ args: { person: x.external } });
export const Deactivated = meta.story({
	args: { person: { name: "Former member", role: "Deactivated account" } },
});
export const Compact = meta.story({ args: { register: "compact" } });
export const Reflow = meta.story({ globals: { viewport: { value: "reflow" } } });
