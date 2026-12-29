import { createFileRoute, redirect } from "@tanstack/react-router";

export const Route = createFileRoute("/_authenticated/admin/login-providers")({
	beforeLoad: ({ search }) => redirect({ to: "/admin/settings/sign-in", search, replace: true }),
});
