import { getPasskeySignInOptions, signInWithPasskey } from "@/api/sdk.gen";
import { assertPasskey } from "@/areas/accounts/signin/passkeys";
import { safeReturnTo } from "@/runtime/auth/return-to";
import { withSessionLock } from "@/runtime/auth/session-lock";

/** Resolves with the path that the server accepted, once the browser holds the new session. */
export async function promptPasskeySignIn(
	returnTo: string | undefined,
	signal: AbortSignal,
): Promise<string> {
	signal.throwIfAborted();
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
	return safeReturnTo(signedIn.data.returnTo);
}
