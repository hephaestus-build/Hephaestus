import { createFileRoute, redirect } from "@tanstack/react-router";

/** The example of feedback has one address, which needs no sign-in. Saved links to this one lead there. */
export const Route = createFileRoute("/_authenticated/w/$workspaceSlug/example")({
	validateSearch: (search): { view?: "evidence" | "revision" } => ({
		view: search.view === "evidence" || search.view === "revision" ? search.view : undefined,
	}),
	beforeLoad: ({ search }) => {
		throw redirect({ to: "/example", search: { view: search.view }, replace: true });
	},
});
