import { createFileRoute, redirect } from "@tanstack/react-router";

export const Route = createFileRoute("/_authenticated/our-work")({
	beforeLoad: ({ search: { chromeWorkspace } }) => {
		throw redirect({ to: "/home", search: { chromeWorkspace }, hash: "goal", replace: true });
	},
});
