import type { AccountRef, ProviderIdentityRef } from "@/api/types.gen";
import { firstNonBlank } from "@/lib/text";

/**
 * The identity a workspace knows an account by: the one from the workspace's provider, else the
 * first with a login. The server sends only identities from providers this workspace connects.
 */
export function workspaceIdentity(
	account: AccountRef,
	provider?: ProviderIdentityRef["provider"],
): ProviderIdentityRef | undefined {
	const named = account.identities.filter(
		(identity) => firstNonBlank(identity.login) !== undefined,
	);
	return named.find((identity) => identity.provider === provider) ?? named[0];
}

export function accountName(
	account: AccountRef,
	provider?: ProviderIdentityRef["provider"],
): string {
	const identity = workspaceIdentity(account, provider);
	return (
		firstNonBlank(account.displayName, identity?.displayName, identity?.login) ?? "Unnamed account"
	);
}
