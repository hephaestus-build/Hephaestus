import { createElement, lazy } from "react";
import type { SlackThreadPage } from "@/api/types.gen";
import type { ItemParts, OwnItem } from "@/domain/integrations/contract/define-integration";
import { channelOf } from "@/integrations/slack/artwork";
import { formatTime } from "@/lib/dates";
import { authorOf } from "./thread-facts";

const ThreadPage = lazy(async () => {
	const page = await import("./ThreadPage");
	return { default: page.ThreadPage };
});

const OneMessage = lazy(async () => {
	const message = await import("./OneMessage");
	return { default: message.OneMessage };
});

const MESSAGE = "message:";

/** A Slack thread as the page of the item shows it. */
export function ownThread({ work, thread }: SlackThreadPage): OwnItem {
	const itemId = work.item.id;
	const inThread = (anchor: string) =>
		anchor.startsWith(MESSAGE)
			? thread.messages.find(({ id }) => id === anchor.slice(MESSAGE.length))
			: undefined;
	return {
		...work,
		// The messages are the history of a thread.
		history: [],
		partLabel: (anchor) => {
			const message = inThread(anchor);
			return message ? `${authorOf(message).name} · ${formatTime(message.sentAt)}` : null;
		},
		detail: () => ({
			renderItem: (parts: ItemParts) =>
				createElement(ThreadPage, {
					...parts,
					thread,
					itemId,
					channel: channelOf(work.item.reference.place),
				}),
			// `message:<id>` is one message of the thread.
			renderPart: (anchor: string, { review }: ItemParts) =>
				inThread(anchor) || (anchor.startsWith(MESSAGE) && thread.earlier !== undefined)
					? createElement(OneMessage, {
							thread,
							itemId,
							id: anchor.slice(MESSAGE.length),
							review,
						})
					: undefined,
		}),
	};
}
