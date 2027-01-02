import type { UserInfo } from "@/api/types.gen";
import type { ProviderReference, Visible } from "@/domain/items/item-reference";
import { isAvailableReference, isRemovedReference } from "@/domain/navigation/reference-visibility";
import { address } from "@/lib/external-address";
import { hasText } from "@/lib/text";
import type { Actor } from "./Identity";

export function actorFor(person?: ProviderReference): Actor | undefined {
	if (!isAvailableReference(person) || !hasText(person.title) || !hasText(person.nativeLabel)) {
		return;
	}
	return {
		name: person.title,
		id: /^\d+$/u.test(person.id) ? Number(person.id) : undefined,
		handle: person.nativeLabel.replace(/^@/u, ""),
		type: person.kind === "team" ? "group" : undefined,
		avatarUrl: address(person.avatarUrl)?.href,
	};
}

/** A note keeps its place in the thread when the tool no longer names who wrote it. */
export function noteActor(person: ProviderReference | undefined): Actor {
	const known = actorFor(person);
	if (known) {
		return known;
	}
	if (isAvailableReference(person) && hasText(person.title)) {
		return { name: person.title, handle: "", avatarUrl: address(person.avatarUrl)?.href };
	}
	return {
		name: isRemovedReference(person) ? "Removed account" : "Unknown account",
		handle: "",
		type: "unknown",
	};
}

/** The author or a reviewer of the work, with the profile address when the tool sent one. */
export function userActor({ id, login, reference }: UserInfo & { reference: Visible }) {
	return {
		actor: {
			id,
			handle: login,
			name: reference.title ?? login,
			avatarUrl: address(reference.avatarUrl)?.href,
		} satisfies Actor,
		url: address(reference.url)?.href,
	};
}
