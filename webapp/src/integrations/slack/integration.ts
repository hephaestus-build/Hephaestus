import {
	nativeViews,
	type LibraryAdapter,
} from "@/domain/integrations/contract/define-integration";
import { columns } from "@/domain/items/work-columns";
import { activityNouns } from "./declaration/vocabulary";
import { tool } from "./tool";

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
