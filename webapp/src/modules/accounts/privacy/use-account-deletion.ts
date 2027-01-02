import { useMutation } from "@tanstack/react-query";
import { useState } from "react";

import { deleteCurrentUser } from "@/api/sdk.gen";
import {
	isProblemType,
	problemDetailOf,
	type StepUpChallenge,
	stepUpChallengeOf,
} from "@/lib/problem-detail";
import { hasText } from "@/lib/text";
import { toast } from "@/lib/toast";
import type { DeleteAccountSettingProps } from "@/modules/accounts/privacy/DeleteAccountSetting";
import { useRecentSignIn } from "@/modules/accounts/signin/use-recent-sign-in";
import { recordAccountDeleted } from "@/runtime/auth/account-deleted-notice";
import { useAuth } from "@/runtime/auth/AuthContext";

// The server requires the confirmation header to equal the caller's own account id
// (a deliberate "you know who you are" guard against forged/CSRF-style deletes).
// The sign-in page notice is recorded only when the server accepts the deletion.
async function deleteOwnAccount(accountId: string): Promise<void> {
	try {
		const { data, response } = await deleteCurrentUser({
			headers: { "X-Confirm-Delete": accountId },
			throwOnError: true,
		});
		// 202: the server accepted the deletion, and an instance admin must finish it.
		recordAccountDeleted(accountId, { needsAdmin: response.status === 202, request: data });
	} catch (error) {
		if (isProblemType(error, "journal-pending")) {
			recordAccountDeleted(accountId, { needsAdmin: false });
		} else {
			throw error;
		}
	}
}

/** GDPR Art. 17 account deletion of the signed-in account. */
export function useAccountDeletion({
	solelyOwned,
	onAccountDeleted,
	signInReturnTo,
}: Pick<DeleteAccountSettingProps, "solelyOwned"> & {
	/** Called after the server accepts the deletion (e.g. open the sign-in page). */
	onAccountDeleted: () => void | Promise<void>;
	/** Where a recent sign-in, asked for before the deletion, comes back to. */
	signInReturnTo?: string;
}): DeleteAccountSettingProps {
	const { getUserId } = useAuth();
	const accountId = getUserId();
	// Deleting an account cannot be undone, so the server asks for a recent sign-in instead of deleting.
	const [challenge, setChallenge] = useState<StepUpChallenge>();
	const confirmAccess = useRecentSignIn(challenge !== undefined, signInReturnTo);
	const deleteAccount = useMutation({
		mutationFn: deleteOwnAccount,
		onSuccess: async () => {
			await onAccountDeleted();
		},
		onError: (error) => {
			const stepUp = stepUpChallengeOf(error);
			if (stepUp !== undefined) {
				setChallenge(stepUp);
				return;
			}
			toast.error("We could not delete your account", { description: problemDetailOf(error) });
		},
	});
	return {
		available: hasText(accountId),
		deleting: deleteAccount.isPending,
		solelyOwned,
		onDelete: () => {
			if (hasText(accountId)) {
				deleteAccount.mutate(accountId);
			}
		},
		confirmation: {
			open: challenge !== undefined,
			onOpenChange: (open) => {
				if (!open) {
					setChallenge(undefined);
				}
			},
			maxAgeSeconds: challenge?.maxAgeSeconds,
			...confirmAccess,
		},
	};
}
