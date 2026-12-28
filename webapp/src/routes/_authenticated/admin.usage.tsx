import { createFileRoute, redirect } from "@tanstack/react-router";

export const Route = createFileRoute("/_authenticated/admin/usage")({
	beforeLoad: ({ search }) => redirect({ to: "/admin/models/usage", search, replace: true }),
});
