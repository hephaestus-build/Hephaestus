import type { SlackMessage } from "@/api/types.gen";
import { isAvailableReference } from "@/domain/navigation/reference-visibility";
import { address } from "@/lib/external-address";
import { firstNonBlank } from "@/lib/text";
import type { Person } from "./Person";

/** Stands for an author without a name. It never borrows another person's name. */
export const unknownAccount: Person = { name: "Unknown account", unknown: true };

/** The messages of a thread that are on the page. */
export interface ShownThread {
	/** Oldest first. */
	messages: readonly SlackMessage[];
	/** Slack has messages of this thread that Hephaestus does not have. */
	incomplete: boolean;
	/** Older replies wait to be loaded. */
	hasEarlier: boolean;
}

export function authorOf({ author }: Pick<SlackMessage, "author">): Person {
	const name = isAvailableReference(author)
		? firstNonBlank(author.title, author.nativeLabel)
		: undefined;
	return name === undefined ? unknownAccount : { name, photo: address(author?.avatarUrl)?.href };
}

/** The message that started the thread, if it is here. */
export function openingOf({ messages: [first] }: Pick<ShownThread, "messages">) {
	return first?.reply === false ? first : undefined;
}

/** Facts that the messages prove. Part of a thread proves no count and no list of people. */
export function threadFacts(thread: ShownThread) {
	const { messages, incomplete, hasEarlier } = thread;
	const opening = openingOf(thread);
	const started = opening && { by: authorOf(opening), at: opening.sentAt };
	if (incomplete || hasEarlier) {
		return { started };
	}
	const replies = messages.filter((message) => message.reply);
	const named = new Map<string, Person>();
	for (const message of messages) {
		const person = authorOf(message);
		if (message.author && person !== unknownAccount && !named.has(message.author.id)) {
			named.set(message.author.id, person);
		}
	}
	return {
		started,
		replies: replies.length,
		lastReply: replies.at(-1)?.sentAt,
		people: [...named].map(([id, person]) => ({ id, person })),
		hasUnnamed: messages.some((message) => authorOf(message) === unknownAccount),
	};
}
