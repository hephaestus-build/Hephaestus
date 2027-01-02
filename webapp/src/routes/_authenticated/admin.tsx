import {
	createFileRoute,
	Outlet,
	redirect,
	retainSearchParams,
	useMatchRoute,
} from "@tanstack/react-router";
import type { ReactNode } from "react";
import { RestoreHoldBanner } from "@/areas/operations/recovery/admin/RestoreHoldBanner";
import { useRestoreBarrier } from "@/areas/operations/recovery/use-restore-barrier";
import { readRetry } from "@/lib/panel-state";
import type { Route as RootRoute } from "@/routes/__root";

import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { problemIsRetryable } from "@/lib/problem-detail";
import { useAuth } from "@/runtime/auth/AuthContext";
import { isAppAdmin as hasInstanceRole, resolveCurrentUser } from "@/runtime/auth/guard";

import { organizationPage } from "@/app/shell/commands/admin-pages";

export const Route = createFileRoute("/_authenticated/admin")({
	search: {
		middlewares: [retainSearchParams<typeof RootRoute.types.fullSearchSchema>(["chromeWorkspace"])],
	},
	beforeLoad: async ({ context, location }) => {
		const user = await resolveCurrentUser(context.queryClient);
		const isOrganizationAdmin = user?.roles?.includes("organization_admin") === true;
		const allowed = organizationPage(location.pathname, { isOrganizationAdmin })
			? isOrganizationAdmin
			: hasInstanceRole(user);
		if (!allowed) {
			throw redirect({ to: "/" });
		}
		return { isOrganizationAdmin };
	},
	component: AdminLayout,
});

function AdminLayout() {
	const { isAppAdmin } = useAuth();
	return (
		<>
			{isAppAdmin && <InstanceBanner />}
			<Outlet />
		</>
	);
}

function InstanceBanner() {
	const onSettingsPage = useMatchRoute()({ to: "/admin/settings" }) !== false;
	const { barrierQuery } = useRestoreBarrier(!onSettingsPage);
	const hold =
		barrierQuery.isError && !problemIsRetryable(barrierQuery.error)
			? undefined
			: barrierQuery.data?.pages[0];
	let topStrip: ReactNode = null;
	if (hold?.state === "UP") {
		topStrip = <RestoreHoldBanner heldSince={hold.heldSince} />;
	} else if (barrierQuery.isError && !onSettingsPage) {
		topStrip = (
			<QueryErrorAlert
				error={barrierQuery.error}
				title="We could not load the recovery status"
				{...readRetry(barrierQuery)}
			/>
		);
	}
	return topStrip ? (
		<div data-slot="page-notice" className="mx-auto mb-6 w-full max-w-6xl">
			{topStrip}
		</div>
	) : null;
}
