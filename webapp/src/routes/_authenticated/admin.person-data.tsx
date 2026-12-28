import { createFileRoute, redirect } from "@tanstack/react-router";
import { z } from "zod";

export const Route = createFileRoute("/_authenticated/admin/person-data")({
	validateSearch: z.object({ requestId: z.uuid().optional().catch(undefined) }),
	beforeLoad: ({ search, location }) => {
		throw redirect({
			to: "/admin/people/requests",
			search,
			hash: location.hash,
			replace: true,
		});
	},
});
