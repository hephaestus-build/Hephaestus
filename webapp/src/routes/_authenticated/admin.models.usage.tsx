import { createFileRoute, redirect } from "@tanstack/react-router";

export const Route = createFileRoute("/_authenticated/admin/models/usage")({
	beforeLoad: ({ location, search }) =>
		redirect({ to: "/admin/settings/usage", search, hash: location.hash, replace: true }),
});
