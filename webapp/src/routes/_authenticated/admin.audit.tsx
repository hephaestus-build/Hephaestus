import { createFileRoute, redirect } from "@tanstack/react-router";
import { auditSearchSchema } from "@/areas/operations/admin/audit/audit-search";

export const Route = createFileRoute("/_authenticated/admin/audit")({
	validateSearch: auditSearchSchema,
	beforeLoad: ({ search, location }) => {
		throw redirect({
			to: "/admin/settings/audit",
			search,
			hash: location.hash,
			replace: true,
		});
	},
});
