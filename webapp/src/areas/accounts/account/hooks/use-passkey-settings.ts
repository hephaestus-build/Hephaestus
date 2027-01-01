import {
	type Mutation,
	skipToken,
	useMutation,
	useMutationState,
	useQuery,
	useQueryClient,
} from "@tanstack/react-query";
import { useEffect, useState } from "react";
import { panelState } from "@/lib/panel-state";
import { useQueryReadRefusal } from "@/runtime/tanstack-query/use-query-read-refusal";

import { getPasskeyStatusOptions } from "@/api/@tanstack/react-query.gen";
import {
	createPasskeyRecoveryCodes,
	getPasskeyRegistrationOptions,
	getPasskeyVerificationOptions,
	recoverPasskeys,
	registerPasskey,
	removePasskey,
	updatePasskeyProtection,
	verifyPasskey,
} from "@/api/sdk.gen";
import { passkeyPromptCanceled, passkeysSupported } from "@/areas/accounts/lib/passkey-support";
import {
	assertPasskey,
	createPasskey,
	defaultPasskeyLabel,
} from "@/areas/accounts/signin/passkeys";
import type { ConfirmAccessDialogProps } from "@/components/patterns/access/ConfirmAccessDialog";
import { signInChoice } from "@/domain/integrations/login";
import {
	isProblemType,
	problemIsRetryable,
	type StepUpChallenge,
	stepUpChallengeOf,
	problemDetailOf,
} from "@/lib/problem-detail";
import { hasText } from "@/lib/text";
import { withSessionLock } from "@/runtime/auth/session-lock";
import { useRecentSignIn } from "@/runtime/auth/use-recent-sign-in";

import type {
	PasskeyAction,
	PasskeySectionProps,
} from "@/areas/accounts/account/settings/PasskeySection";

// The browser reports a closed, timed-out or declined prompt alike, so the copy blames none of them.
const PROMPT_CANCELED = "The passkey check did not finish. Try again when you’re ready.";

/**
 * The server's `passkey-required` refusal sends the reader to passkey settings, where this refusal
 * is read, so this page says what to do here instead.
 */
const CONFIRMATION_EXPIRED =
	"Your passkey confirmation has expired. Verify your passkey again, then retry.";

const CHANGE_KEY = ["passkeyChange"];
const RECOVERY_CODES_KEY = ["passkeyRecoveryCodes"];

interface PasskeyChange {
	kind: PasskeyAction;
	credentialId?: string;
	execute: () => Promise<void>;
}

interface RecoveryCodes {
	codes: string[];
	/** The visit that shows them. Absent while nobody has seen them. */
	shownIn?: symbol;
}

/**
 * The one owner of passkey enrollment, verification and management, for settings and for the
 * challenge page alike. `onVerified` runs only after the server accepted a verification the
 * developer started; nothing that the server refused before is sent again. `signInReturnTo` is
 * where a recent sign-in, asked for before a first passkey, comes back to; by default this page.
 * `showsCodes` names the place that shows new recovery codes. Settings open over a page that can use
 * this hook too, so the codes go to the place that asked for them.
 */
export function usePasskeySettings({
	onVerified,
	signInReturnTo,
	showsCodes,
}: {
	onVerified?: () => void;
	signInReturnTo?: string;
	showsCodes?: "settings" | "instance-settings";
} = {}) {
	const queryClient = useQueryClient();
	const [challenge, setChallenge] = useState<StepUpChallenge>();
	const confirmation = useRecentSignIn(challenge !== undefined, signInChoice, signInReturnTo);
	const options = getPasskeyStatusOptions();
	const status = useQuery(options);
	useQueryReadRefusal(options.queryKey, status.isError, status.error);
	// The server answers with the codes once, also when the reader left the settings in the meantime.
	// They wait for the next visit, and no visit shows them after the one that showed them first.
	const [visit] = useState(() => Symbol("visit"));
	const codesKey = [...RECOVERY_CODES_KEY, showsCodes];
	const { data: made } = useQuery<RecoveryCodes | null>({
		queryKey: codesKey,
		queryFn: skipToken,
		gcTime: Infinity,
	});
	// The server keeps one set, so a change that ends it ends what every place shows.
	const forgetRecoveryCodes = () => {
		queryClient.setQueriesData({ queryKey: RECOVERY_CODES_KEY }, null);
	};
	const recoveryCodes =
		made != null && (made.shownIn === undefined || made.shownIn === visit) ? made.codes : undefined;
	const [ceremony, setCeremony] = useState<PasskeyAction>();
	const [ceremonyError, setCeremonyError] = useState<unknown>();
	const mutation = useMutation({
		mutationKey: CHANGE_KEY,
		mutationFn: async (change: PasskeyChange) => change.execute(),
		onMutate: () => {
			setCeremonyError(undefined);
		},
		onError: (error) => {
			setChallenge(stepUpChallengeOf(error));
		},
		onSettled: async () => {
			await queryClient.invalidateQueries();
		},
	});
	const [running] = useMutationState<
		PasskeyChange | undefined,
		Mutation<unknown, Error, PasskeyChange>
	>({
		filters: { mutationKey: CHANGE_KEY, status: "pending" },
		select: ({ state }) => state.variables,
	});
	const codesReadable =
		status.isSuccess || (status.isRefetchError && problemIsRetryable(status.error));
	useEffect(() => {
		if (codesReadable && made != null && made.shownIn === undefined) {
			queryClient.setQueryData<RecoveryCodes>([...RECOVERY_CODES_KEY, showsCodes], {
				...made,
				shownIn: visit,
			});
		}
	}, [codesReadable, made, queryClient, showsCodes, visit]);
	const register = async (label: string) => {
		setCeremony("register");
		setCeremonyError(undefined);
		const name = hasText(label.trim()) ? label.trim() : defaultPasskeyLabel(new Date());
		try {
			const { data } = await getPasskeyRegistrationOptions({ throwOnError: true });
			const credentialJson = await createPasskey(data.optionsJson);
			await mutation.mutateAsync({
				kind: "register",
				execute: async () => {
					await withSessionLock(async () =>
						registerPasskey({
							body: { challengeId: data.challengeId, credentialJson, label: name },
							throwOnError: true,
						}),
					);
				},
			});
		} catch (error) {
			setCeremonyError(error);
			setChallenge(stepUpChallengeOf(error));
			// Refused before the mutation, which is what reads the status after every change: read it
			// here, or a confirmation that aged out still shows as recent and hides Verify.
			if (isProblemType(error, "passkey-required")) {
				void status.refetch();
			}
		}
		setCeremony(undefined);
	};
	const verify = async () => {
		setCeremony("verify");
		setCeremonyError(undefined);
		try {
			const { data } = await getPasskeyVerificationOptions({ throwOnError: true });
			const credentialJson = await assertPasskey(data.optionsJson);
			await mutation.mutateAsync({
				kind: "verify",
				execute: async () => {
					await withSessionLock(async () =>
						verifyPasskey({
							body: { challengeId: data.challengeId, credentialJson },
							throwOnError: true,
						}),
					);
				},
			});
		} catch (error) {
			setCeremonyError(error);
			setChallenge(stepUpChallengeOf(error));
			setCeremony(undefined);
			return;
		}
		setCeremony(undefined);
		onVerified?.();
	};
	// A new browser/options failure takes precedence over the previous mutation's refusal.
	let operationError = ceremonyError;
	if (operationError === undefined && mutation.isError) {
		operationError = mutation.error;
	}
	let error: string | undefined;
	if (passkeyPromptCanceled(operationError)) {
		error = PROMPT_CANCELED;
	} else if (isProblemType(operationError, "passkey-required")) {
		error = CONFIRMATION_EXPIRED;
	} else if (ceremonyError !== undefined) {
		error = problemDetailOf(ceremonyError, "The passkey operation did not complete. Try again.");
	} else if (mutation.isError) {
		error = problemDetailOf(
			mutation.error,
			"We could not complete the passkey operation. Try again.",
		);
	}
	return {
		/** The action the server last accepted in this visit, such as a registration just finished. */
		completed: mutation.isSuccess ? mutation.variables.kind : undefined,
		section: {
			state: panelState(status, (passkeys) => ({ status: "ready" as const, passkeys })),
			pendingAction: ceremony ?? running?.kind,
			pendingCredentialId: running?.credentialId,
			supported: passkeysSupported(),
			// Codes are shown once. A temporary outage after creation must not hide them.
			recoveryCodes: codesReadable ? recoveryCodes : undefined,
			operationError: error,
			onRegister: (label) => {
				void register(label);
			},
			onVerify: () => {
				void verify();
			},
			onProtection: (enabled) =>
				mutation.mutate({
					kind: "protection",
					execute: async () => {
						await withSessionLock(async () =>
							updatePasskeyProtection({ body: { enabled }, throwOnError: true }),
						);
					},
				}),
			onRemove: (credentialId) =>
				mutation.mutate({
					kind: "remove",
					credentialId,
					execute: async () => {
						await withSessionLock(async () =>
							removePasskey({ path: { credentialId }, throwOnError: true }),
						);
						forgetRecoveryCodes();
					},
				}),
			onCreateRecoveryCodes: () =>
				mutation.mutate({
					kind: "codes",
					execute: async () => {
						forgetRecoveryCodes();
						const { data } = await createPasskeyRecoveryCodes({ throwOnError: true });
						queryClient.setQueryData<RecoveryCodes>(codesKey, { codes: data.codes });
					},
				}),
			onRecover: (code) =>
				mutation.mutate({
					kind: "recover",
					execute: async () => {
						await withSessionLock(async () =>
							recoverPasskeys({ body: { code }, throwOnError: true }),
						);
						forgetRecoveryCodes();
					},
				}),
		} satisfies PasskeySectionProps,
		confirmation: {
			open: challenge !== undefined,
			onOpenChange: (open) => {
				if (!open) {
					setChallenge(undefined);
				}
			},
			maxAgeSeconds: challenge?.maxAgeSeconds,
			...confirmation,
		} satisfies ConfirmAccessDialogProps,
	};
}
