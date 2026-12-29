import { nativeViews, type Glyph, type LibraryAdapter } from "@/integrations/define-integration";
import { Mark } from "@/integrations/slack/components/Mark";
import { channelState, messageState } from "@/integrations/slack/components/states";
import {
	Canvas,
	Channel,
	Connect,
	Direct,
	Document,
	Group,
	Huddle,
	List,
	Message,
	Private,
	Reaction,
	Thread,
	Workflow,
} from "@/integrations/slack/foundations/glyphs";
import type { ChannelInfo } from "@/integrations/slack/items/thread/Channel";

const kinds = new Map<string, Glyph>([
	["chat.thread", Thread],
	["chat.message", Message],
	["chat.canvas", Canvas],
	["chat.list", List],
	["chat.huddle", Huddle],
	["chat.file", Document],
	["chat.reaction", Reaction],
	["chat.dm", Direct],
	["chat.user_group", Group],
	["chat.workflow", Workflow],
]);
export function channelTraits(
	traits?: readonly { code: string }[],
): Pick<ChannelInfo, "visibility" | "external"> {
	const privateChannel = traits?.some((t) => t.code === "PRIVATE") === true;
	const publicChannel = traits?.some((t) => t.code === "PUBLIC") === true ? "public" : undefined;
	// Slack also shares channels between workspaces in one organization.
	const connect = traits?.some((t) => t.code === "SLACK_CONNECT") === true;
	return {
		visibility: privateChannel ? "private" : publicChannel,
		external: connect ? true : undefined,
	};
}
export const adapter = {
	...nativeViews(async () => import("@/integrations/slack/items/thread/Preview")),
	provider: "SLACK",
	name: "Slack",
	mark: Mark,
	kind(kind: string, traits?: readonly { code: string }[]) {
		if (kind !== "chat.channel") {
			return kinds.get(kind);
		}
		const { visibility, external } = channelTraits(traits);
		if (visibility === "private") {
			return Private;
		}
		if (external !== undefined) {
			return Connect;
		}
		return visibility === "public" ? Channel : Message;
	},
	state(kind, state) {
		// A quiet thread can trigger a review. Slack does not give the thread a settled state.
		if (kind === "chat.message") {
			if (state === "EDITED") {
				return messageState.edited;
			}
			if (state === "DELETED") {
				return messageState.deleted;
			}
		}
		return kind === "chat.channel" && state === "ARCHIVED" ? channelState.archived : undefined;
	},
} satisfies LibraryAdapter;
