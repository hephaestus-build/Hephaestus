import type { LibraryAdapter, Artwork } from "@/integrations/define-integration";
import { columns } from "@/integrations/items/work-columns";
import { Mark } from "@/integrations/slack/components/Mark";
import { formatTime } from "@/lib/dates";
import { people } from "./people";

export const activityNouns = {
	CREATED: { one: "first message", many: "first messages" },
	REPLIED: { one: "reply", many: "replies" },
};

export const adapter = {
	people,
	partLabel(anchor, { discussion }) {
		const message = discussion?.messages.find(({ ts }) => anchor === `message:${ts}`);
		return message
			? [message.authorName, formatTime(message.sentAt)].filter(Boolean).join(" · ")
			: null;
	},
	activityMeasures: [
		{
			key: "slack.thread",
			kind: "chat.thread",
			states: [],
			label: "Threads",
			columns: [
				columns.title("Thread"),
				columns.author("Started by"),
				columns.opened,
				columns.updated("Last activity"),
			],
		},
	],
	activityNouns: new Map(Object.entries(activityNouns)),
	provider: "SLACK",
	publicHost: "slack.com",
	scopeKind: "chat.channel",
	places: "Channels",
	name: "Slack",
	mark: Mark,
	order: 2,
	artwork: async (): Promise<Artwork> => {
		const { adapter: artwork } = await import("./artwork");
		return artwork;
	},
} satisfies LibraryAdapter;
