import { createFileRoute, redirect } from "@tanstack/react-router";

export const Route = createFileRoute("/_authenticated/our-work")({
	beforeLoad: ({ search }) => {
		throw redirect({ to: "/home", search, hash: "goal", replace: true });
	},
});
