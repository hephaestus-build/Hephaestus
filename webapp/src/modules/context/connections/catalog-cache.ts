import { getIntegrationCatalog } from "@/api/sdk.gen";
import { inlinePasskey } from "@/runtime/auth/passkey-challenge";

/** Exercise the passkey interceptor without a cache hit or a query retry. */
export async function requestCatalog(workspaceSlug: string, challenge: "inline" | "global") {
	const path = { workspaceSlug };
	return challenge === "inline"
		? getIntegrationCatalog({ path, ...inlinePasskey, throwOnError: true })
		: getIntegrationCatalog({ path });
}
