import { useEffect, useState } from "react";
import type { z } from "zod";

import { useConfirmAccess } from "@/hooks/use-confirm-access";
import { stepUpChallengeOf } from "@/lib/problem-detail";
import { useAuth } from "@/runtime/auth/AuthContext";

export function useCredentialConfirmation(
	write: { error: unknown; reset: () => void },
	beforeSignIn?: () => void,
) {
	const challenge = stepUpChallengeOf(write.error);
	const confirm = useConfirmAccess(challenge !== undefined);
	return {
		open: challenge !== undefined,
		maxAgeSeconds: challenge?.maxAgeSeconds,
		onOpenChange: (open: boolean) => {
			if (!open) {
				write.reset();
			}
		},
		providers: confirm.providers,
		loading: confirm.loading,
		error: confirm.error,
		retrying: confirm.retrying,
		onRetry: confirm.retry,
		onSignIn: (registrationId: string) => {
			beforeSignIn?.();
			confirm.signIn(registrationId);
		},
	};
}

// The provider takes over the tab. Only the fields named by the schema may survive that navigation.
export function useSignInDraft<T>(scope: string, schema: z.ZodType<T>) {
	const account = useAuth().getUserId();
	const key = account === undefined ? undefined : `confirm-access:${account}:${scope}`;
	const [draft, setDraft] = useState(() => {
		let restored: T | undefined;
		try {
			const stored = key === undefined ? null : sessionStorage.getItem(key);
			if (stored !== null) {
				restored = schema.safeParse(JSON.parse(stored)).data;
			}
		} catch {
			// A browser can refuse storage or hold an unreadable draft.
		}
		return restored;
	});

	useEffect(() => {
		try {
			if (key !== undefined) {
				sessionStorage.removeItem(key);
			}
		} catch {
			// Sign-in also works without storage.
		}
	}, [key]);

	return {
		draft,
		setDraft,
		save: (fields: T) => {
			const parsed = schema.safeParse(fields);
			try {
				if (key !== undefined && parsed.success) {
					sessionStorage.setItem(key, JSON.stringify(parsed.data));
				}
			} catch {
				// Storage can be full. Never prevent the sign-in.
			}
		},
	};
}
