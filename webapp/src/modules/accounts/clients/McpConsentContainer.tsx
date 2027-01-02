import { useMutation, useQuery } from "@tanstack/react-query";
import { useLocation, useRouter } from "@tanstack/react-router";
import { startTransition, useOptimistic, useState } from "react";

import {
	approveMcpConsentRequestMutation,
	getMcpConsentRequestOptions,
	refuseMcpConsentRequestMutation,
} from "@/api/@tanstack/react-query.gen";
import { problemDetailOf, problemStatusOf, stepUpChallengeOf } from "@/lib/problem-detail";
import { usePasskeySettings } from "@/modules/accounts/signin/use-passkey-settings";
import { useRecentSignIn } from "@/modules/accounts/signin/use-recent-sign-in";
import {
	type McpAuthorizationError,
	McpConsentPage,
	type McpConsentPasskey,
	type McpConsentState,
} from "./McpConsentPage";

interface McpConsentContainerProps {
	/** The consent request that waits at the server. Without one and without a refusal, the page loads. */
	request: string | undefined;
	/** Why the client cannot connect. */
	refusal: McpAuthorizationError | undefined;
	/** The scopes that the account left out. */
	leftOut: readonly string[];
	onLeftOutChange: (leftOut: string[]) => Promise<void>;
}

/** Reads a client's request for access, and sends the browser back to the client with the answer. */
export function McpConsentContainer({
	request,
	refusal,
	leftOut: savedLeftOut,
	onLeftOutChange,
}: McpConsentContainerProps) {
	// The box changes at once: the address follows a moment later.
	const [leftOut, showLeftOut] = useOptimistic(savedLeftOut);
	const consent = useQuery({
		...getMcpConsentRequestOptions({ path: { requestId: request ?? "" } }),
		enabled: request !== undefined,
		retry: false,
	});
	const chosenScopes = (consent.data?.scopes ?? []).filter((scope) => !leftOut.includes(scope));
	const [unsafeLocation, setUnsafeLocation] = useState(false);
	// The server checked the client's redirect; a scheme other than HTTP(S) still never runs here.
	const leave = (location: string) => {
		if (/^https?:\/\//iu.test(location)) {
			window.location.assign(location);
		} else {
			setUnsafeLocation(true);
		}
	};
	const approve = useMutation({
		...approveMcpConsentRequestMutation(),
		onSuccess: (answer) => leave(answer.redirectUri),
	});
	// Where the workspace's admin passkey policy asks for a passkey, Allow is the passkey step-up that
	// every admin change uses, and the approval follows once the server accepted it. The grant then
	// holds that confirmation until it is revoked or goes unused for 90 days.
	const router = useRouter();
	const { href: returnTo } = useLocation();
	const passkeys = usePasskeySettings({
		signInReturnTo: returnTo,
		onVerified: () => {
			if (request !== undefined) {
				approve.mutate({ path: { requestId: request }, body: { scopes: chosenScopes } });
			}
		},
	});
	const needsPasskey = consent.data?.passkeyRequired === true && consent.data.refusal === undefined;
	const refuse = useMutation({
		...refuseMcpConsentRequestMutation(),
		onSuccess: (answer) => leave(answer.redirectUri),
	});
	// Approving grants access, so the server may ask for a recent sign-in. Signing in again returns here,
	// to the same request, which waits 10 minutes.
	const challenge = approve.isError ? stepUpChallengeOf(approve.error) : undefined;
	const confirmAccess = useRecentSignIn(challenge !== undefined, returnTo);

	let state: McpConsentState;
	if (refusal !== undefined) {
		state = { status: "invalid", reason: refusal };
	} else if (
		request === undefined ||
		consent.isPending ||
		(needsPasskey && passkeys.section.state.status === "loading")
	) {
		state = { status: "loading" };
	} else if (consent.isError) {
		state =
			problemStatusOf(consent.error) === 404
				? { status: "gone" }
				: {
						status: "error",
						message: problemDetailOf(consent.error, "The request could not be loaded."),
						onRetry: () => {
							void consent.refetch();
						},
					};
	} else if (unsafeLocation) {
		state = { status: "invalid", reason: "INVALID_REDIRECT_URI" };
	} else if ((approve.isError && challenge === undefined) || refuse.isError) {
		state = {
			status: "error",
			message: problemDetailOf(approve.error ?? refuse.error, "Your answer could not be sent."),
			onRetry: () => {
				approve.reset();
				refuse.reset();
				void consent.refetch();
			},
		};
	} else if (needsPasskey && passkeys.section.state.status === "error") {
		state = {
			status: "error",
			message: problemDetailOf(passkeys.section.state.error, "We could not load your passkeys."),
			onRetry: passkeys.section.state.onRetry,
		};
	} else {
		const path = { requestId: request };
		// A successful answer stays pending while the browser leaves for the client.
		let pending: "passkey" | "approve" | "refuse" | undefined;
		if (passkeys.section.pendingAction === "verify") {
			pending = "passkey";
		} else if (approve.isPending || approve.isSuccess) {
			pending = "approve";
		} else if (refuse.isPending || refuse.isSuccess) {
			pending = "refuse";
		}
		let passkey: McpConsentPasskey | undefined;
		if (needsPasskey) {
			if (!passkeys.section.supported) {
				passkey = { status: "unsupported" };
			} else if (
				passkeys.section.state.status === "ready" &&
				passkeys.section.state.passkeys.credentials.length === 0
			) {
				passkey = {
					status: "add",
					// Adding a passkey ends the account's other sessions and pending client requests, this one
					// too, so the client's sign-in starts again afterwards.
					onAdd: () => {
						void router.navigate({ to: "/settings", hash: "passkeys" });
					},
				};
			} else {
				passkey = { status: "confirm", error: passkeys.section.operationError };
			}
		}
		state = {
			status: "ready",
			request: consent.data,
			chosenScopes,
			onScopeChange: (scope, chosen) => {
				const next = chosen ? leftOut.filter((other) => other !== scope) : [...leftOut, scope];
				startTransition(async () => {
					showLeftOut(next);
					await onLeftOutChange(next);
				});
			},
			passkey,
			pending,
			onApprove: needsPasskey
				? passkeys.section.onVerify
				: () => approve.mutate({ path, body: { scopes: chosenScopes } }),
			onRefuse: () => refuse.mutate({ path }),
		};
	}

	return (
		<McpConsentPage
			state={state}
			confirmAccess={{
				open: challenge !== undefined,
				onOpenChange: (open) => {
					if (!open) {
						approve.reset();
					}
				},
				maxAgeSeconds: challenge?.maxAgeSeconds,
				...confirmAccess,
			}}
		/>
	);
}
