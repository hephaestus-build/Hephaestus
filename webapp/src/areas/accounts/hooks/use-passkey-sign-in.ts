import { useEffect, useRef, useState } from "react";

import type { SignInButtonsProps } from "@/areas/accounts/auth/SignInButtons";
import { passkeyPromptCanceled, passkeysSupported } from "@/areas/accounts/lib/passkey-support";
import { problemStatusOf } from "@/lib/problem-detail";

/** Every page loads this hook, so the prompt and its schemas load on the first use. */
async function signIn(returnTo: string | undefined, signal: AbortSignal) {
	try {
		const { promptPasskeySignIn } = await import("@/areas/accounts/lib/passkey-sign-in");
		window.location.assign(await promptPasskeySignIn(returnTo, signal));
		return "signed-in";
	} catch (error) {
		if (signal.aborted || passkeyPromptCanceled(error)) {
			return "canceled";
		}
		const status = problemStatusOf(error);
		const unavailable = status === undefined ? error instanceof TypeError : status >= 500;
		return unavailable ? "unavailable" : "refused";
	}
}

/** Plain state, not a mutation: the root route uses this hook, and `useMutation` would load with every page. */
export function usePasskeySignIn(
	returnTo?: string,
	open = true,
	showChoices?: () => void,
): SignInButtonsProps["passkey"] {
	const attempt = useRef<AbortController | null>(null);
	const [status, setStatus] = useState<"ready" | "pending" | "refused" | "unavailable">("ready");
	useEffect(
		() => () => {
			attempt.current?.abort();
			if (open) {
				setStatus("ready");
			}
		},
		[open],
	);
	if (!passkeysSupported()) {
		return { status: "unsupported" };
	}
	const run = async () => {
		attempt.current?.abort();
		const current = new AbortController();
		attempt.current = current;
		setStatus("pending");
		const outcome = await signIn(returnTo, current.signal);
		if (attempt.current !== current) {
			return;
		}
		setStatus(outcome === "canceled" || outcome === "signed-in" ? "ready" : outcome);
		if (outcome !== "signed-in" && !current.signal.aborted) {
			showChoices?.();
		}
	};
	return {
		status,
		onSignIn: () => {
			void run();
		},
	};
}
