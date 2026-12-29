import { createFileRoute, redirect } from "@tanstack/react-router";

export const Route = createFileRoute("/_authenticated/admin/models/")({
	beforeLoad: ({ location, search }) =>
		redirect({ to: "/admin/settings/models", search, hash: location.hash, replace: true }),
});
