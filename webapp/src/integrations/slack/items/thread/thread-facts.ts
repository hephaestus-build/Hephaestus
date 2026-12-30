import type { VisibleReference, WorkDiscussion, WorkMessage } from "@/api/types.gen";
import { address } from "@/lib/external-address";
import { firstNonBlank, hasText } from "@/lib/text";
import type { Person } from "./Person";

/** Stands for an author the tool gave no name for. It never borrows another person's name. */
export const unknownAccount: Person = { name: "Unknown account", unknown: true };

export function threadAuthors(actors?: readonly VisibleReference[]) {
	const people = new Map(actors?.map((actor) => [actor.id, actor]));
	return function author({ author: id, authorName }: Pick<WorkMessage, "author" | "authorName">) {
		const actor = people.get(id);
		const name = firstNonBlank(authorName, actor?.title, actor?.nativeLabel, id);
		// A bare member ID identifies an account to Slack only.
		return !hasText(name) || /^[UW][A-Z0-9]+$/u.test(name)
			? unknownAccount
			: { name, photo: address(actor?.avatarUrl)?.href };
	};
}

/** Facts that the messages prove. A partial thread proves no count and no last reply. */
export function threadFacts(
	{ messages, partial, threadTs }: WorkDiscussion,
	actors?: readonly VisibleReference[],
) {
	const author = threadAuthors(actors);
	const first = messages.find((message) => !message.reply && message.ts === threadTs);
	if (partial) {
		return { started: first && { by: author(first), at: first.sentAt } };
	}
	const replies = messages.filter((message) => message.reply);
	const named = new Map<string, Person>();
	const unnamed = new Set<string>();
	for (const message of messages) {
		const person = author(message);
		if (person.unknown === true) {
			unnamed.add(message.author);
		} else if (!named.has(message.author)) {
			named.set(message.author, person);
		}
	}
	return {
		started: first && { by: author(first), at: first.sentAt },
		replies: replies.length,
		lastReply: replies.at(-1)?.sentAt,
		people: [...named.values()],
		unknownPeople: unnamed.size,
	};
}
