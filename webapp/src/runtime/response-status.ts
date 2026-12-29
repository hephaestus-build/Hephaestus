import type { Client } from "@/api/client";
import { isRecord } from "@/lib/is-record";
import { problemStatusOf } from "@/lib/problem-detail";

/**
 * Gives each refused request its HTTP status, also where a proxy answered without a problem body. A
 * failure without a status then always means that no answer came, so a page never mistakes a refusal
 * for a lost connection. Returns the function that removes it.
 */
export function nameResponseStatus(client: Client): () => void {
	const id = client.interceptors.error.use((failure, response) => {
		if (response === undefined || response.ok || problemStatusOf(failure) !== undefined) {
			return failure;
		}
		return { ...(isRecord(failure) && failure), status: response.status };
	});
	return () => {
		client.interceptors.error.eject(id);
	};
}
