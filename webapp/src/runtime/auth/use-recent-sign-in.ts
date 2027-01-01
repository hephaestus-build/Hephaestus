import { useQueries } from "@tanstack/react-query";

import { listIdentityProvidersOptions } from "@/api/@tanstack/react-query.gen";
import type { IdentityProviderView } from "@/api/types.gen";
import { combinePanelStates, queryLoadState } from "@/lib/panel-state";
import { isSignInProvider } from "@/lib/sign-in-providers";
import { authClient } from "@/runtime/auth/auth-client";
import { currentUserQueryOptions } from "@/runtime/auth/guard";

/** `returnTo` is where signing in again lands; by default the page that asked. */
export function useRecentSignIn<T>(
	enabled: boolean,
	choice: (provider: IdentityProviderView) => T,
	returnTo?: string,
) {
	const [instanceProviders, currentUser] = useQueries({
		queries: [
			{ ...listIdentityProvidersOptions(), enabled },
			{ ...currentUserQueryOptions(), enabled },
		],
	});

	const linked = currentUser.data?.linkedProviders ?? [];
	const load = combinePanelStates([queryLoadState(instanceProviders), queryLoadState(currentUser)]);
	const providers = (instanceProviders.data ?? []).filter(
		(provider) =>
			isSignInProvider(provider) &&
			provider.serverId !== undefined &&
			linked.some((link) => link.serverId === provider.serverId),
	);
	return {
		state:
			load.status === "ready"
				? { status: "ready" as const, providers: providers.map(choice) }
				: load,
		onSignIn: (registrationId: string) => {
			authClient.login(
				registrationId,
				returnTo ?? `${window.location.pathname}${window.location.search}`,
			);
		},
	};
}
