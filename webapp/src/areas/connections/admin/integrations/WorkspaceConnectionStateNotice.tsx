import { CircleAlertIcon, KeyRoundIcon, PlugZapIcon, WebhookOffIcon } from "lucide-react";
import type * as React from "react";

import type { ConnectionProblem, IntegrationKind } from "@/api/types.gen";
import { RelativeTime } from "@/components/patterns/content/RelativeTime";
import { definitionFor } from "@/components/patterns/status/status-def";
import { Alert, AlertDescription, AlertRegion, AlertTitle } from "@/components/ui/alert";

import { connectionProblemCopy } from "./connection-problem-copy";

const PROBLEM_ICON = {
	CREDENTIAL_UNREADABLE: <KeyRoundIcon />,
	PROVIDER_SUSPENDED: <PlugZapIcon />,
	PROVIDER_REFUSED: <PlugZapIcon />,
	CREDENTIAL_REFUSED: <KeyRoundIcon />,
	CREDENTIAL_SHARED: <KeyRoundIcon />,
	CREDENTIAL_EXPIRING: <KeyRoundIcon />,
	WEBHOOK_UNAVAILABLE: <WebhookOffIcon />,
	WEBHOOK_AT_OTHER_ADDRESS: <WebhookOffIcon />,
	WEBHOOK_CONNECTION_ERROR: <WebhookOffIcon />,
	WEBHOOK_HTTP_ERROR: <WebhookOffIcon />,
} satisfies Record<string, React.ReactNode>;

export interface WorkspaceConnectionStateNoticeProps {
	/** What the server reports as wrong with an ACTIVE connection. The server sends none for any other state. */
	problem?: ConnectionProblem;
	kind: IntegrationKind;
	/** The integration as the admin knows it — "Slack", "GitHub", "Outline". */
	displayName: string;
	/**
	 * This instance has turned the integration off, so no repair is possible yet. The caller shows who can
	 * enable it.
	 */
	notEnabled?: boolean;
	className?: string;
}

/**
 * The one place a problem with an ACTIVE connection is explained to an admin. Every integration
 * renders it, so the same problem reads the same for each. A problem stops or limits sync, or will
 * stop it, so it warns.
 *
 * The region waits for a connection that needs attention. It takes no space while the connection
 * is healthy.
 */
export function WorkspaceConnectionStateNotice({
	problem,
	kind,
	displayName,
	notEnabled,
	className,
}: WorkspaceConnectionStateNoticeProps) {
	const problemCopy = problem && connectionProblemCopy(problem, kind, displayName, notEnabled);
	return (
		<AlertRegion className={className}>
			{problem && problemCopy && (
				<Alert variant="warning">
					{definitionFor(PROBLEM_ICON, problem.type, <CircleAlertIcon />)}
					<AlertTitle>{problemCopy.title}</AlertTitle>
					<AlertDescription>
						{problemCopy.happened} {problemCopy.repair} {problemCopy.afterwards}
						{problem.since && (
							<>
								{" "}
								Found <RelativeTime value={problem.since} />.
							</>
						)}
					</AlertDescription>
				</Alert>
			)}
		</AlertRegion>
	);
}
