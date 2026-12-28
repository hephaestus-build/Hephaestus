import { createFileRoute, redirect } from "@tanstack/react-router";

export const Route = createFileRoute("/_authenticated/w/$workspaceSlug/mentoring-plans")({
	beforeLoad: ({ params }) => {
		throw redirect({
			to: "/home/plans",
			search: { chromeWorkspace: params.workspaceSlug },
			replace: true,
		});
	},
});
