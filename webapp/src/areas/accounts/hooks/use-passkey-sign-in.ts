import { useEffect, useRef, useState } from "react";

import { passkeyPromptCanceled, passkeysSupported } from "@/areas/accounts/lib/passkey-support";
import type { SignInButtonsProps } from "@/areas/accounts/signin/SignInButtons";
import { problemStatusOf } from "@/lib/problem-detail";

/** Every page loads this hook, so the prompt and its schemas stay out of it until a passkey button shows. */
const loadPrompt = async () => import("@/areas/accounts/signin/hooks/passkey-sign-in");

async function signIn(returnTo: string | undefined, signal: AbortSignal) {
	try {
		const { promptPasskeySignIn } = await loadPrompt();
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

interface PasskeySignInOptions {
	/** Whether the sign-in page or dialog is open. Closing it ends the attempt. */
	open?: boolean;
	/** Whether a passkey button is on the screen. */
	shown?: boolean;
	/** Offers the other ways to sign in after an attempt that did not succeed. */
	showChoices?: () => void;
}

/** Plain state, not a mutation: the root route uses this hook, and `useMutation` would load with every page. */
export function usePasskeySignIn(
	returnTo?: string,
	{ open = true, shown = open, showChoices }: PasskeySignInOptions = {},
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
	const supported = passkeysSupported();
	useEffect(() => {
		if (shown && supported) {
			// The prompt is then ready before the press. If this fails, a press asks again. A browser can keep
			// the failure until the page reloads, so the "unavailable" message asks for a reload.
			loadPrompt().catch(() => undefined);
		}
	}, [shown, supported]);
	if (!supported) {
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
