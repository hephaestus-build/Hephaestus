import type { AccountRef } from "@/api/types.gen";
import { isAvailableReference } from "@/domain/navigation/reference-visibility";
import { firstNonBlank } from "@/lib/text";

// A workspace can have several accounts on the same tool. Order does not identify a person.
export function workspaceIdentity(account: AccountRef) {
	const identities = account.identities
		.map((identity) => identity.reference)
		.filter(isAvailableReference);
	return identities.length === 1 ? identities[0] : undefined;
}

export function accountName(account: AccountRef): string {
	const identity = workspaceIdentity(account);
	return (
		firstNonBlank(account.displayName, identity?.title, identity?.nativeLabel) ?? "Unnamed account"
	);
}
