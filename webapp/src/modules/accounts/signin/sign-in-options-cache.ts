import type { QueryClient } from "@tanstack/react-query";

import { listIdentityProvidersQueryKey } from "@/api/@tanstack/react-query.gen";
import type { IdentityProviderView } from "@/api/types.gen";

/** Keeps the sign-in options in `client`, so a story reads them from no server. */
export function keepSignInOptions(client: QueryClient, providers: IdentityProviderView[]) {
	client.setQueryData(listIdentityProvidersQueryKey(), providers);
}
