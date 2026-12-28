import { createFileRoute, redirect } from "@tanstack/react-router";
import { z } from "zod";

export const Route = createFileRoute("/_authenticated/admin/users")({
	validateSearch: z.object({ q: z.string().max(200).optional().catch(undefined) }),
	beforeLoad: ({ search, location }) => {
		throw redirect({
			to: "/admin/people",
			search,
			hash: location.hash,
			replace: true,
		});
	},
});
