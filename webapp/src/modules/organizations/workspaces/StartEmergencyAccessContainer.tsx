import { useNavigate } from "@tanstack/react-router";

import type { StepUpChallenge } from "@/lib/problem-detail";
import { useStartEmergencyAccess } from "@/modules/organizations/workspaces/use-emergency-access";

import { StartEmergencyAccess, type StartEmergencyAccessProps } from "./StartEmergencyAccess";

/** Starts emergency access to a workspace of the organization and opens its settings. */
export function StartEmergencyAccessContainer({
	organization,
	onCancel,
	onSignInNeeded,
}: {
	organization: StartEmergencyAccessProps["organization"] & { id: number };
	onCancel: () => void;
	onSignInNeeded: (challenge: StepUpChallenge) => void;
}) {
	const navigate = useNavigate();
	const access = useStartEmergencyAccess(organization.id, {
		onSignInNeeded,
		onStarted: (workspaceId) => {
			void navigate({
				to: "/w/$workspaceSlug/admin/settings",
				params: { workspaceSlug: `~${workspaceId}` },
			});
		},
	});
	return <StartEmergencyAccess organization={organization} onCancel={onCancel} {...access} />;
}
