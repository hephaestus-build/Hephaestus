import type { LibraryAdapter, Artwork } from "@/integrations/define-integration";
import { columns } from "@/integrations/items/work-columns";
import { formatTime } from "@/lib/dates";
import { people } from "./people";
import { tool } from "./tool";

export const activityNouns = {
	CREATED: { one: "first message", many: "first messages" },
	REPLIED: { one: "reply", many: "replies" },
};

export const adapter = {
	...tool,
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
	scopeKind: "chat.channel",
	places: "Channels",
	artwork: async (): Promise<Artwork> => {
		const { adapter: artwork } = await import("./artwork");
		return artwork;
	},
} satisfies LibraryAdapter;
