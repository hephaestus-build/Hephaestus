import { lazy, Suspense, useEffect } from "react";
import type { CredentialDraft } from "@/lib/sign-in-draft";

import { stepUpChallengeOf } from "@/lib/problem-detail";

/** Loads when the server asks for a recent sign-in before it saves a token or key. */
const CredentialConfirmationContainer = lazy(
	async () => import("./CredentialConfirmationContainer"),
);

export function credentialConfirmation(
	write: { error: unknown; reset: () => void },
	returnFocusId: string,
	draft?: CredentialDraft,
) {
	const challenge = stepUpChallengeOf(write.error);
	return challenge === undefined ? null : (
		<Suspense fallback={<p role="status">Loading sign-in options…</p>}>
			<CredentialConfirmationContainer
				maxAgeSeconds={challenge.maxAgeSeconds}
				onDismiss={write.reset}
				returnFocusId={returnFocusId}
				draft={draft}
			/>
		</Suspense>
	);
}

// Consume on mount. A preload or a navigation that never shows the form must leave it available.
export function useCredentialDraft(draft: { key: string; fields: CredentialDraft | null } | null) {
	const key = draft?.key;
	useEffect(() => {
		if (key !== undefined) {
			try {
				sessionStorage.removeItem(key);
			} catch {
				// Storage can be unavailable.
			}
		}
	}, [key]);
	return draft?.fields;
}
