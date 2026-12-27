import { Suspense } from "react";
import type { CredentialDraft } from "@/lib/sign-in-draft";

import { stepUpChallengeOf } from "@/lib/problem-detail";
import { ConfirmAccess } from "@/routes/_authenticated";

export function credentialConfirmation(
	write: { error: unknown; reset: () => void },
	draft?: CredentialDraft,
) {
	const challenge = stepUpChallengeOf(write.error);
	return challenge === undefined ? null : (
		<Suspense fallback={<p role="status">Loading sign-in options…</p>}>
			<ConfirmAccess maxAgeSeconds={challenge.maxAgeSeconds} dismiss={write.reset} draft={draft} />
		</Suspense>
	);
}
