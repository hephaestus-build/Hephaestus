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
import { SilentModeBanner } from "@/areas/actions/admin/instance/SilentModeBanner";
import { StoppedBanner } from "@/areas/actions/admin/instance/StoppedBanner";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { problemIsRetryable } from "@/lib/problem-detail";
import { useAuth } from "@/runtime/auth/AuthContext";
import { isAppAdmin, resolveCurrentUser } from "@/runtime/auth/guard";
import { useQueryReadRefusal } from "@/runtime/tanstack-query/use-query-read-refusal";

/**
 * The client is not a security boundary — every `/admin` endpoint is enforced server-side by
 * `hasAuthority('app_admin')` (ADR 0017), so this guard only avoids a pointless flash of admin UI.
 *
 * The banner of silent mode or of the emergency stop is pinned by the layout rather than per page: an engaged brake must stay
 * visible wherever the operator navigates.
 */
export const Route = createFileRoute("/_authenticated/admin")({
	search: {
		middlewares: [retainSearchParams<typeof RootRoute.types.fullSearchSchema>(["chromeWorkspace"])],
	},
	beforeLoad: async ({ context }) => {
		const user = await resolveCurrentUser(context.queryClient);
		if (!isAppAdmin(user)) {
			throw redirect({ to: "/" });
		}
	},
	component: AdminLayout,
});

function AdminLayout() {
	const { getUserId } = useAuth();
	const silentModeOptions = adminGetSilentModeOptions();
	const silentModeQuery = useQuery(silentModeOptions);
	useQueryReadRefusal(silentModeOptions.queryKey, silentModeQuery.isError, silentModeQuery.error);
	const silentMode =
		silentModeQuery.isError && !problemIsRetryable(silentModeQuery.error)
			? undefined
			: silentModeQuery.data;
	const stopOptions = adminGetEmergencyStopOptions();
	const stopQuery = useQuery(stopOptions);
	useQueryReadRefusal(stopOptions.queryKey, stopQuery.isError, stopQuery.error);
	const stop =
		stopQuery.isError && !problemIsRetryable(stopQuery.error) ? undefined : stopQuery.data;
	const failedQuery = silentModeQuery.isError ? silentModeQuery : stopQuery;
	// The settings page owns the errors of both reads; a second alert here would just stack on it.
	const onSettingsPage = useMatchRoute()({ to: "/admin/settings" }) !== false;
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
	return (
		<>
			{topStrip ? (
				<div data-slot="page-notice" className="mx-auto mb-6 w-full max-w-6xl">
					{topStrip}
				</div>
			) : null}
			<Outlet />
		</>
	);
}
