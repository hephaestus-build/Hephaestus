import { useMutation } from "@tanstack/react-query";
import { unsubscribeEmailMutation } from "@/api/@tanstack/react-query.gen";
import { createClient } from "@/api/client";
import environment from "@/environment";

// This capability must work independently of stale sessions and CSRF cookies.
const anonymousClient = createClient({
	baseUrl: environment.serverUrl,
	credentials: "omit",
	referrerPolicy: "no-referrer",
});

export function useUnsubscribe(token: string) {
	const { isPending, isSuccess, isError, mutate } = useMutation(
		unsubscribeEmailMutation({ client: anonymousClient }),
	);
	return {
		isPending,
		isSuccess,
		isError,
		confirm: () => {
			if (!isPending) {
				mutate({ path: { token }, body: { "List-Unsubscribe": "One-Click" } });
			}
		},
	};
}
