import { finishFigmaAccess } from "@/api/sdk.gen";
import { toast } from "@/lib/toast";

import { takeDestination } from "./figma-access";

/** Ends the sign-in at Figma with what its address says. Gives the workspace where the member started. */
export async function finishAccess(params: URLSearchParams) {
	const state = params.get("state");
	const code = params.get("code");
	const path = takeDestination(state);
	if (!path || state === null) {
		toast.error("Start the Figma access check again from Work.");
		return;
	}
	try {
		if (code === null || code.length === 0 || code.length > 4096) {
			throw new Error("Missing Figma authorization.");
		}
		await finishFigmaAccess({ path, body: { state, code }, throwOnError: true });
		toast.success("Figma authorized. Paste a file link to confirm your access.");
	} catch {
		toast.error("Couldn’t verify your linked Figma account. Start the access check again.");
	}
	return path.workspaceSlug;
}
