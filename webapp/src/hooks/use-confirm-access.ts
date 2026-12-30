import { useQueries } from "@tanstack/react-query";

import { listIdentityProvidersOptions } from "@/api/@tanstack/react-query.gen";
import { signInChoice } from "@/integrations/login";
import { combinePanelStates, queryLoadState } from "@/lib/panel-state";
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
	const load = combinePanelStates([queryLoadState(instanceProviders), queryLoadState(currentUser)]);
	const providers = (instanceProviders.data ?? []).filter(
		(provider) =>
			isSignInProvider(provider) &&
			hasText(provider.baseUrl) &&
			linked.some(
				(link) =>
					link.type?.toUpperCase() === provider.providerType?.toUpperCase() &&
					link.serverUrl === provider.baseUrl,
			),
	);
	return {
		state:
			load.status === "ready"
				? { status: "ready" as const, providers: providers.map(signInChoice) }
				: load,
		onSignIn: (registrationId: string) => {
			authClient.login(
				registrationId,
				returnTo ?? `${window.location.pathname}${window.location.search}`,
			);
		},
	};
}
