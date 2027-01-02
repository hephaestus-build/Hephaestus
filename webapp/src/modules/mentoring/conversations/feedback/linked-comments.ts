import type { OwnFeedbackCopyRef } from "@/api/types.gen";
import { address } from "@/lib/external-address";

/** Several receipts can point at one comment. Keep them in their original order, by receipt ID. */
export function linkedComments(copies: readonly OwnFeedbackCopyRef[]) {
	return copies.flatMap((copy) => {
		const url = address(copy.externalUrl)?.href;
		return url === undefined ? [] : [{ id: copy.id, url }];
	});
}
