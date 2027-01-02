import { useQuery } from "@tanstack/react-query";

import { listIdentityProvidersOptions } from "@/api/@tanstack/react-query.gen";
import { queryLoadState } from "@/lib/panel-state";
import type { SignInOptions } from "@/modules/accounts/signin/SignInButtons";

/** Discovery changes only when an operator reconfigures sign-in. */
const PROVIDER_STALE_TIME_MS = 5 * 60 * 1000;

/** The accounts that this server offers for sign-in. */
export const useIdentityProviders = () => useQuery(listIdentityProvidersOptions());

export function useSignInProviders(enabled = true): SignInOptions {
	const query = useQuery({
		...listIdentityProvidersOptions(),
		staleTime: PROVIDER_STALE_TIME_MS,
		enabled,
	});
	if (query.data) {
		return { status: "ready", providers: query.data };
	}
	const state = queryLoadState(query);
	return state.status === "error" ? state : { status: "loading" };
}
