import { useQuery } from "@tanstack/react-query";
import {
	createFileRoute,
	Outlet,
	redirect,
	retainSearchParams,
	useMatchRoute,
} from "@tanstack/react-router";
import type { ReactNode } from "react";
import { readRetry } from "@/lib/panel-state";
import type { Route as RootRoute } from "@/routes/__root";

import {
	adminGetEmergencyStopOptions,
	adminGetSilentModeOptions,
} from "@/api/@tanstack/react-query.gen";
import { SilentModeBanner } from "@/areas/context/items/commands/admin/SilentModeBanner";
import { StoppedBanner } from "@/areas/context/items/commands/admin/StoppedBanner";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { problemIsRetryable } from "@/lib/problem-detail";
import { useAuth } from "@/runtime/auth/AuthContext";
import { isAppAdmin as hasInstanceRole, resolveCurrentUser } from "@/runtime/auth/guard";
import { useQueryReadRefusal } from "@/runtime/tanstack-query/use-query-read-refusal";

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
	const { getUserId } = useAuth();
	// On Settings the page starts both reads and handles their errors. The banner observes the same cache.
	const onSettingsPage = useMatchRoute()({ to: "/admin/settings" }) !== false;
	const silentModeOptions = adminGetSilentModeOptions();
	const silentModeQuery = useQuery({ ...silentModeOptions, enabled: !onSettingsPage });
	useQueryReadRefusal(silentModeOptions.queryKey, silentModeQuery.isError, silentModeQuery.error);
	const silentMode =
		silentModeQuery.isError && !problemIsRetryable(silentModeQuery.error)
			? undefined
			: silentModeQuery.data;
	const stopOptions = adminGetEmergencyStopOptions();
	const stopQuery = useQuery({ ...stopOptions, enabled: !onSettingsPage });
	useQueryReadRefusal(stopOptions.queryKey, stopQuery.isError, stopQuery.error);
	const stop =
		stopQuery.isError && !problemIsRetryable(stopQuery.error) ? undefined : stopQuery.data;
	const failedQuery = silentModeQuery.isError ? silentModeQuery : stopQuery;
	let topStrip: ReactNode = null;
	if (stop?.engaged === true) {
		topStrip = <StoppedBanner stoppedAt={stop.stoppedAt} />;
	} else if (silentMode?.engaged === true) {
		topStrip = <SilentModeBanner silentMode={silentMode} readerId={getUserId()} />;
	} else if (failedQuery.isError && !onSettingsPage) {
		// Unknown delivery state is not "delivering": say so rather than silently showing nothing.
		topStrip = (
			<QueryErrorAlert
				error={failedQuery.error}
				title="We could not load the instance delivery state"
				{...readRetry(failedQuery)}
			/>
		);
	}
	return topStrip ? (
		<div data-slot="page-notice" className="mx-auto mb-6 w-full max-w-6xl">
			{topStrip}
		</div>
	) : null;
}
