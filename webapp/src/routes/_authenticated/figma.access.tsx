import { createFileRoute, redirect } from "@tanstack/react-router";

export const Route = createFileRoute("/_authenticated/figma/access")({
	beforeLoad: async ({ location, preload }) => {
		if (preload || typeof window === "undefined") {
			return;
		}
		const { byProvider } = await import("@/domain/integrations/registry");
		const params = new URLSearchParams(location.searchStr);
		const workspaceSlug = await byProvider.get("FIGMA")?.memberAccess?.finish(params);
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
