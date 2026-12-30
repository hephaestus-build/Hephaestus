import { address } from "@/lib/external-address";
import { isAvailableReference, type ProviderReference } from "@/lib/item-reference";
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
