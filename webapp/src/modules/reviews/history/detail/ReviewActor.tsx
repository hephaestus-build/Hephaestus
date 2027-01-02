import type { AccountRef } from "@/api/types.gen";
import { RefGroup } from "@/domain/items/RefGroup";
import { isVisibleReference } from "@/domain/navigation/reference-visibility";
import { accountName } from "@/domain/people/account-name";
import { hasText } from "@/lib/text";

export function ReviewActor({ account }: { account: AccountRef | null }) {
	if (account === null) {
		return "an account that no longer exists";
	}
	const identities = account.identities
		.map(({ reference }) => reference)
		.filter(isVisibleReference);
	if (identities.length === 0) {
		return accountName(account);
	}
	return (
		<>
			{hasText(account.displayName) && <>{account.displayName} </>}
			<RefGroup items={identities} level="short" />
		</>
	);
}
