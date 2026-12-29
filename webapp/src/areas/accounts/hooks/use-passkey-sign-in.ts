import { useMutation } from "@tanstack/react-query";
import { useEffect, useRef } from "react";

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

export function usePasskeySignIn(
	returnTo?: string,
	open = true,
	showChoices?: () => void,
): SignInButtonsProps["passkey"] {
	const attempt = useRef<AbortController | null>(null);
	const signIn = useMutation({
		networkMode: "always",
		retry: false,
		mutationFn: async (signal: AbortSignal) => {
			// The first two tabs must see the same binding cookie. Release the lock before the prompt.
			const { data } = await withSessionLock(async () =>
				getPasskeySignInOptions({ signal, throwOnError: true }),
			);
			signal.throwIfAborted();
			const credentialJson = await assertPasskey(data.optionsJson, signal);
			signal.throwIfAborted();
			const signedIn = await withSessionLock(async () =>
				signInWithPasskey({
					signal,
					body: { challengeId: data.challengeId, credentialJson },
					query: { returnTo: safeReturnTo(returnTo) },
					throwOnError: true,
				}),
			);
			signal.throwIfAborted();
			window.location.assign(safeReturnTo(signedIn.data.returnTo));
		},
	});
	const { reset } = signIn;
	useEffect(() => {
		if (!open) {
			reset();
		}
		return () => attempt.current?.abort();
	}, [open, reset]);
	if (!passkeysSupported()) {
		return { status: "unsupported" };
	}
	const onSignIn = () => {
		attempt.current?.abort();
		attempt.current = new AbortController();
		signIn.mutate(attempt.current.signal, {
			onError: (_error, signal) => {
				if (!signal.aborted) {
					showChoices?.();
				}
			},
		});
	};
	if (signIn.isError && !passkeyPromptCanceled(signIn.error)) {
		const status = problemStatusOf(signIn.error);
		const unavailable = status === undefined ? signIn.error instanceof TypeError : status >= 500;
		return { status: unavailable ? "unavailable" : "refused", onSignIn };
	}
	return { status: signIn.isPending ? "pending" : "ready", onSignIn };
}
