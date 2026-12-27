import { useQueries } from "@tanstack/react-query";
import { useLocation } from "@tanstack/react-router";
import { ConfirmAccessDialog } from "@/areas/accounts/auth/ConfirmAccessDialog";
import { useFocusOnLeave } from "@/components/common/use-focus-on-leave";
import type { CredentialDraft } from "@/lib/sign-in-draft";
import { useAuth } from "@/runtime/auth/AuthContext";

import { listIdentityProvidersOptions } from "@/api/@tanstack/react-query.gen";
import { readInFlight } from "@/components/common/panel-state";
import { isSignInProvider } from "@/lib/sign-in-providers";
import { hasText } from "@/lib/text";
import { authClient } from "@/runtime/auth/auth-client";
import { currentUserQueryOptions } from "@/runtime/auth/guard";

/** `returnTo` is where signing in again lands; by default the page that asked. */
export function useConfirmAccess(enabled: boolean, returnTo?: string) {
	const [instanceProviders, currentUser] = useQueries({
		queries: [
			{ ...listIdentityProvidersOptions(), enabled },
			{ ...currentUserQueryOptions(), enabled },
		],
	});

	// Both origins, or both OIDC issuers, are canonical on the server, so a registration on another
	// instance of the same provider type — which would sign into a different account — never matches.
	const linked = currentUser.data?.linkedProviders ?? [];
	// Retry reads again only what failed: a healthy read that also ran could finish last and hold
	// the dialog between states after the failed one recovered.
	const failed = [instanceProviders, currentUser].filter((query) => query.isError);
	const retrying = failed.some(readInFlight);

	return {
		providers: (instanceProviders.data ?? []).filter(
			(provider) =>
				isSignInProvider(provider) &&
				hasText(provider.baseUrl) &&
				linked.some(
					(link) =>
						link.type?.toUpperCase() === provider.providerType?.toUpperCase() &&
						link.serverUrl === provider.baseUrl,
				),
		),
		loading: instanceProviders.isPending || currentUser.isPending,
		error: instanceProviders.isError || currentUser.isError,
		retrying,
		retry: () => {
			if (retrying) {
				return;
			}
			for (const query of failed) {
				void query.refetch({ cancelRefetch: false });
			}
		},
		signIn: (registrationId: string) => {
			authClient.login(
				registrationId,
				returnTo ?? `${window.location.pathname}${window.location.search}`,
			);
		},
	};
}

export async function loadCredentialConfirmation() {
	const { saveDraft } = await import("@/lib/sign-in-draft");
	function ConfirmAccess({
		maxAgeSeconds,
		dismiss,
		returnFocusId,
		draft,
	}: {
		maxAgeSeconds?: number;
		dismiss: () => void;
		returnFocusId: string;
		draft?: CredentialDraft;
	}) {
		const confirm = useConfirmAccess(true);
		const contentRef = useFocusOnLeave(returnFocusId);
		const path = useLocation({ select: (location) => location.pathname });
		const account = useAuth().getUserId();
		return (
			<ConfirmAccessDialog
				open
				contentRef={contentRef}
				maxAgeSeconds={maxAgeSeconds}
				onOpenChange={(open) => {
					if (!open) {
						dismiss();
					}
				}}
				providers={confirm.providers}
				loading={confirm.loading}
				error={confirm.error}
				retrying={confirm.retrying}
				onRetry={confirm.retry}
				onSignIn={(registrationId) => {
					if (account !== undefined && draft) {
						saveDraft(`confirm-access:${account}:${path}`, draft);
					}
					confirm.signIn(registrationId);
				}}
			/>
		);
	}
	return { default: ConfirmAccess };
}
