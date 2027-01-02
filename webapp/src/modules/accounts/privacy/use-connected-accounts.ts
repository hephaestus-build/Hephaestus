import { useQuery } from "@tanstack/react-query";

import { listLinkedIdentitiesQueryKey } from "@/api/@tanstack/react-query.gen";
import { listLinkedIdentities } from "@/api/sdk.gen";
import { hasText } from "@/lib/text";
import { toast } from "@/lib/toast";
import { useIdentityProviders } from "@/modules/accounts/signin/use-sign-in-providers";

/** The accounts that the person can sign in with, and those that this server offers. */
export function useConnectedAccounts() {
	const linkedIdentitiesQuery = useQuery({
		queryKey: listLinkedIdentitiesQueryKey({}),
		queryFn: async ({ signal }) => {
			const { data } = await listLinkedIdentities({ signal, throwOnError: true });
			// Consume the confirmation before TanStack Query caches the identities.
			return data.map(({ linkConfirmation, ...identity }) => {
				if (hasText(linkConfirmation)) {
					toast.success(`Connected ${linkConfirmation}`);
				}
				return identity;
			});
		},
	});

	const identityProvidersQuery = useIdentityProviders();
	return { linkedIdentitiesQuery, identityProvidersQuery };
}
