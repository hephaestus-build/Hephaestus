import { createElement, Fragment, lazy, Suspense } from "react";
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
import { adapter as integration, activityNouns } from "./integration";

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
	["chat.thread", Thread],
	["chat.thread.settled", Thread],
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
const ThreadFacts = lazy(async () => {
	const facts = await import("./items/thread/ThreadFacts");
	return { default: facts.ThreadFacts };
});

export const adapter = {
	// The item page renders the messages. This adds what Slack shows beside them.
	workDetail({ discussion, item, history }) {
		const { reference } = item;
		if (!discussion || discussion.messages.length === 0 || !isAvailableReference(reference)) {
			return;
		}
		const { place, origin } = reference;
		const name =
			isAvailableReference(place) && (place.kind === "chat.channel" || place.kind === "channel")
				? firstNonBlank(place.nativeLabel, place.title)
				: undefined;
		const channel =
			name !== undefined && isAvailableReference(place)
				? {
						name,
						...channelTraits(place.traits),
						archived: place.state?.code === "ARCHIVED" ? true : undefined,
					}
				: undefined;
		const actors = history.flatMap(({ actor }) =>
			isAvailableReference(actor) &&
			actor.kind === "person" &&
			actor.origin.provider === origin.provider &&
			actor.origin.sourceKey === origin.sourceKey
				? [actor]
				: [],
		);
		const { messages, threadTs, partial } = discussion;
		// Part of a thread proves no count. Without its channel or first message, nothing is left to show.
		const facts =
			channel !== undefined ||
			!partial ||
			messages.some((message) => !message.reply && message.ts === threadTs);
		return {
			content: createElement(Fragment),
			sidebar: facts
				? createElement(
						Suspense,
						{ fallback: null },
						createElement(ThreadFacts, { discussion, actors, channel }),
					)
				: undefined,
		};
	},
	...integration,
	discussion: lazy(async () => {
		const { ThreadMessages } = await import("./items/thread/ThreadMessages");
		return { default: ThreadMessages };
	}),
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
