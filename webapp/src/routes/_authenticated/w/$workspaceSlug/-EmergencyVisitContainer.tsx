import { useQueryClient } from "@tanstack/react-query";
import { useNavigate } from "@tanstack/react-router";
import { differenceInMilliseconds } from "date-fns";
import { useEffect, useEffectEvent } from "react";

import type { EmergencyVisit, Workspace } from "@/api/types.gen";
import { ConfirmAccessDialog } from "@/components/patterns/access/ConfirmAccessDialog";
import { useRecentSignIn } from "@/modules/accounts/signin/use-recent-sign-in";
import { EmergencyAccessBar } from "@/modules/organizations/workspaces/EmergencyAccessBar";
import { useEndEmergencyAccess } from "@/modules/organizations/workspaces/use-emergency-access";
import { forgetWorkspace } from "@/runtime/tanstack-query/invalidate-workspace-reads";

/** The bar over a workspace that an admin opened through emergency access. It leaves when the time is over. */
export function EmergencyVisitContainer({
	workspace,
	grant,
}: {
	workspace: Workspace;
	grant: EmergencyVisit;
}) {
	const navigate = useNavigate();
	const client = useQueryClient();
	function leave() {
		forgetWorkspace(client, workspace.workspaceSlug);
		void navigate({ to: "/admin/settings", replace: true });
	}
	const expire = useEffectEvent(leave);
	useEffect(() => {
		const timer = window.setTimeout(
			() => expire(),
			Math.max(0, differenceInMilliseconds(grant.expiresAt, new Date())),
		);
		return () => window.clearTimeout(timer);
	}, [grant.expiresAt]);
	const { challenge, clearChallenge, ...end } = useEndEmergencyAccess(workspace.id, grant, leave);
	const confirmAccess = useRecentSignIn(challenge !== undefined);
	return (
		<>
			<EmergencyAccessBar
				organizationName={grant.organizationName}
				workspaceName={workspace.displayName}
				expiresAt={grant.expiresAt}
				{...end}
			/>
			<ConfirmAccessDialog
				open={challenge !== undefined}
				onOpenChange={(open) => {
					if (!open) {
						clearChallenge();
					}
				}}
				maxAgeSeconds={challenge?.maxAgeSeconds}
				{...confirmAccess}
			/>
		</>
	);
}
