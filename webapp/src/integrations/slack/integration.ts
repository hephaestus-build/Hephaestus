import type { LibraryAdapter, Artwork } from "@/integrations/define-integration";
import { Mark } from "@/integrations/slack/components/Mark";

export const adapter = {
	activityMeasures: [{ kind: "chat.thread", label: "Threads" }],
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
