import { lazy } from "react";
import type { ProviderPlace } from "@/api/types.gen";
import {
	nativeViews,
	type Glyph,
	type NativeActivity,
	type Artwork,
} from "@/integrations/define-integration";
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
import { isAvailableReference } from "@/lib/item-reference";
import { firstNonBlank } from "@/lib/text";
import { tool } from "./tool";
import { activityNouns } from "./vocabulary";

const activities = new Map<string, NativeActivity>([
	[
		"CREATED",
		{
			label: "Posted first message",
			icon: Message,
			noun: activityNouns.CREATED,
			decisive: true,
		},
	],
	["REPLIED", { label: "Replied", icon: Thread, noun: activityNouns.REPLIED, decisive: false }],
]);

const kinds = new Map<string, Glyph>([
	["slack.thread", Thread],
	["slack.thread.settled", Thread],
	["message", Message],
	["team", Group],
	["person", Direct],
	["account", Direct],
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
/** The channel of a thread, from the place that the server gives. Another kind of place is no channel. */
export function channelOf(place?: ProviderPlace): ChannelInfo | undefined {
	if (!isAvailableReference(place) || (place.kind !== "chat.channel" && place.kind !== "channel")) {
		return;
	}
	const name = firstNonBlank(place.nativeLabel, place.title);
	return name === undefined
		? undefined
		: {
				name,
				...channelTraits(place.traits),
				archived: place.state?.code === "ARCHIVED" ? true : undefined,
			};
}
export const adapter = {
	sourceSummary: lazy(async () => {
		const { SourceSummary } = await import("./components/SourceSummary");
		return { default: SourceSummary };
	}),
	...tool,
	activity: (kind: string) => activities.get(kind),
	...nativeViews(async () => import("@/integrations/slack/items/thread/Preview")),

	kind(kind: string, traits?: readonly { code: string }[]) {
		if (kind !== "chat.channel" && kind !== "channel") {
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
		if (kind === "chat.message" || kind === "message") {
			if (state === "EDITED") {
				return messageState.edited;
			}
			if (state === "DELETED") {
				return messageState.deleted;
			}
		}
		return (kind === "chat.channel" || kind === "channel") && state === "ARCHIVED"
			? channelState.archived
			: undefined;
	},
} satisfies Artwork;
