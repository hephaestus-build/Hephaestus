import { createFileRoute, redirect } from "@tanstack/react-router";

export const Route = createFileRoute("/_authenticated/admin/users")({
	beforeLoad: ({ search }) => redirect({ to: "/admin/people", search, replace: true }),
});
