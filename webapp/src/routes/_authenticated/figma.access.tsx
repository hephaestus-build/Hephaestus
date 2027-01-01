import { createFileRoute, redirect } from "@tanstack/react-router";
import { finishFigmaAccess } from "@/api/sdk.gen";
import { takeDestination } from "@/integrations/figma/access";
import { toast } from "@/lib/toast";

export const Route = createFileRoute("/_authenticated/figma/access")({
	beforeLoad: async ({ location, preload }) => {
		if (preload || typeof window === "undefined") {
			return;
		}
		const params = new URLSearchParams(location.searchStr);
		const state = params.get("state");
		const code = params.get("code");
		const path = takeDestination(state);
		if (!path || state === null) {
			toast.error("Start the Figma access check again from Work.");
			throw redirect({ to: "/", replace: true });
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
		throw redirect({
			to: "/w/$workspaceSlug/work",
			params: { workspaceSlug: path.workspaceSlug },
			search: { tool: ["figma"] },
			replace: true,
		});
	},
});
