import { createFileRoute, redirect } from "@tanstack/react-router";
import { auditSearchSchema } from "@/areas/operations/admin/audit/audit-search";

export const Route = createFileRoute("/_authenticated/admin/audit")({
	validateSearch: auditSearchSchema,
	beforeLoad: ({ search }) => redirect({ to: "/admin/settings/audit", search, replace: true }),
});
