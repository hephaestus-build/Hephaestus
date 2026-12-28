import { createFileRoute, redirect } from "@tanstack/react-router";
import { instanceUsageSearchSchema } from "@/areas/ai-models/admin/usage/usage-search";

export const Route = createFileRoute("/_authenticated/admin/usage")({
	validateSearch: instanceUsageSearchSchema,
	beforeLoad: ({ search, location }) => {
		throw redirect({
			to: "/admin/models/usage",
			search,
			hash: location.hash,
			replace: true,
		});
	},
});
