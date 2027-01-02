import { useQuery } from "@tanstack/react-query";

import { getConsentStatusOptions } from "@/api/@tanstack/react-query.gen";

/** What the account answered to the terms and to research, and what the server asks now. */
export function useConsentStatus() {
	return useQuery(getConsentStatusOptions({}));
}
