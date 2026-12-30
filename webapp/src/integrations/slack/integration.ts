import type { LibraryAdapter, Artwork } from "@/integrations/define-integration";
import { Mark } from "@/integrations/slack/components/Mark";
import { people } from "./people";

export const activityNouns = {
	CREATED: { one: "first message", many: "first messages" },
	REPLIED: { one: "reply", many: "replies" },
};

export const adapter = {
	activityMeasures: [{ kind: "chat.thread", label: "Threads" }],
	activityNouns: new Map(Object.entries(activityNouns)),
	people,
	provider: "SLACK",
	publicHost: "slack.com",
	scopeKind: "chat.channel",
	name: "Slack",
	mark: Mark,
	order: 2,
	artwork: async (): Promise<Artwork> => {
		const { adapter: artwork } = await import("./artwork");
		return artwork;
	},
} satisfies LibraryAdapter;
