import type { QueryClient } from "@tanstack/react-query";

import { getConsentStatusOptions, getConsentStatusQueryKey } from "@/api/@tanstack/react-query.gen";
import type { ConsentStatus } from "@/api/types.gen";
import { currentUserQueryOptions } from "@/runtime/auth/guard";

/** Records a consent answer where both the consent page and the gates read it. */
export function rememberConsent(queryClient: QueryClient, status: ConsentStatus) {
	queryClient.setQueryData(getConsentStatusQueryKey({}), status);
	queryClient.setQueryData(
		currentUserQueryOptions().queryKey,
		(user) => user && { ...user, consent: status },
	);
}

/**
 * Whether the account has answered already, such as in another tab. The gates then know it too. A read
 * that fails counts as no answer, because the consent page owns Retry and sign-out.
 */
export async function consentIsAnswered(queryClient: QueryClient) {
	const consent = await queryClient
		.query({ ...getConsentStatusOptions({}), retry: false })
		.catch(() => undefined);
	if (consent?.completed !== true) {
		return false;
	}
	rememberConsent(queryClient, consent);
	return true;
}
