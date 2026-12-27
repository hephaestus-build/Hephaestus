import type { QueryClient } from "@tanstack/react-query";
import { currentUserQueryOptions } from "@/runtime/auth/guard";

// The authenticated route has already resolved this account. Read before the form's first render,
// regardless of when the auth provider's observer renders the same answer.
export async function credentialLoader({
	context,
	location,
	preload,
}: {
	context: { queryClient: QueryClient };
	location: { pathname: string };
	preload: boolean;
}) {
	if (preload) {
		return null;
	}
	const id = context.queryClient.getQueryData(currentUserQueryOptions().queryKey)?.id;
	if (id === undefined) {
		return null;
	}
	const key = `confirm-access:${id}:${location.pathname}`;
	try {
		const raw = sessionStorage.getItem(key);
		if (raw !== null) {
			const { readDraft } = await import("@/lib/sign-in-draft");
			sessionStorage.removeItem(key);
			return readDraft(raw);
		}
	} catch {
		// Sign-in also works without storage.
	}
	return null;
}
