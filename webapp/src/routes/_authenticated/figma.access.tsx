import { createFileRoute, redirect } from "@tanstack/react-router";

export const Route = createFileRoute("/_authenticated/figma/access")({
	beforeLoad: async ({ location, preload }) => {
		if (preload || typeof window === "undefined") {
			return;
		}
		const { finishAccess } =
			await import("@/modules/context/integrations/figma/connections/figma-access-cache");
		const params = new URLSearchParams(location.searchStr);
		const workspaceSlug = await finishAccess(params);
		if (workspaceSlug === undefined) {
			throw redirect({ to: "/", replace: true });
		}
		throw redirect({
			to: "/w/$workspaceSlug/work",
			params: { workspaceSlug },
			search: { tool: ["figma"] },
			replace: true,
		});
	},
});
