import { useQuery } from "@tanstack/react-query";

import { listIdentityProvidersOptions } from "@tumaet/hephaestus-ui/query/@tanstack/react-query.gen";
import type { SignInOptions } from "@/components/auth/SignInButtons";
import { queryLoadState } from "@/components/common/panel-state";

/** Discovery changes only when an operator reconfigures sign-in. */
const PROVIDER_STALE_TIME_MS = 5 * 60 * 1000;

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
