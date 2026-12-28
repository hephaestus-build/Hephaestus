import { createFileRoute, redirect } from "@tanstack/react-router";

export const Route = createFileRoute("/_authenticated/admin/login-providers")({
	beforeLoad: ({ search, location }) => {
		throw redirect({
			to: "/admin/settings/sign-in",
			search,
			hash: location.hash,
			replace: true,
		});
	},
});
