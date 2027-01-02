import type { WorkspaceMembership } from "@/api/types.gen";
import { accountName } from "@/domain/people/account-name";

const NAMEABLE: ReadonlySet<string> = new Set(["ACTIVE", "UNCLAIMED"]);

/** Every current member whom a program can name, also before their first sign-in. */
export function nameableMembers(members: readonly WorkspaceMembership[]) {
	return members
		.filter(({ leftAt, account }) => leftAt === null && NAMEABLE.has(account.status))
		.map(({ account }) => ({
			accountId: account.id,
			name: accountName(account),
			identities: account.identities.map(({ reference }) => reference),
			signedIn: account.status === "ACTIVE",
		}));
}
