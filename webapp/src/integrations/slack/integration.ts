import { nativeViews, type LibraryAdapter } from "@/integrations/define-integration";
import { columns } from "@/integrations/items/work-columns";
import { tool } from "./tool";
import { activityNouns } from "./vocabulary";

export const adapter = {
	...tool,
	...nativeViews(async () => import("@/integrations/slack/items/thread/Preview")),
	workPage: "threads",
	item: async (path, signal) => {
		const { readThread } = await import("./items/thread/read-thread");
		return readThread(path, signal);
	},
	activityMeasures: [
		{
			key: "slack.thread",
			kind: "slack.thread",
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
} satisfies LibraryAdapter;
