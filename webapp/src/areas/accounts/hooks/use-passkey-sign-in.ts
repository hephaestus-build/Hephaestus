import { useMutation } from "@tanstack/react-query";

import { getPasskeySignInOptions, signInWithPasskey } from "@/api/sdk.gen";
import type { SignInButtonsProps } from "@/areas/accounts/auth/SignInButtons";
import {
	assertPasskey,
	passkeyPromptCanceled,
	passkeysSupported,
} from "@/areas/accounts/lib/passkeys";
import { problemStatusOf } from "@/lib/problem-detail";
import { safeReturnTo } from "@/runtime/auth/return-to";
import { withSessionLock } from "@/runtime/auth/session-lock";

export function usePasskeySignIn(returnTo?: string): SignInButtonsProps["passkey"] {
	const signIn = useMutation({
		networkMode: "always",
		retry: false,
		mutationFn: async () => {
			const { data } = await getPasskeySignInOptions({ throwOnError: true });
			const credentialJson = await assertPasskey(data.optionsJson);
			const signedIn = await withSessionLock(async () =>
				signInWithPasskey({
					body: { challengeId: data.challengeId, credentialJson },
					query: { returnTo: safeReturnTo(returnTo) },
					throwOnError: true,
				}),
			);
			window.location.assign(safeReturnTo(signedIn.data.returnTo));
		},
	});
	if (!passkeysSupported()) {
		return { status: "unsupported" };
	}
	const onSignIn = () => signIn.mutate();
	if (signIn.isError && !passkeyPromptCanceled(signIn.error)) {
		const status = problemStatusOf(signIn.error);
		const unavailable = status === undefined ? signIn.error instanceof TypeError : status >= 500;
		return { status: unavailable ? "unavailable" : "refused", onSignIn };
	}
	return { status: signIn.isPending ? "pending" : "ready", onSignIn };
}
