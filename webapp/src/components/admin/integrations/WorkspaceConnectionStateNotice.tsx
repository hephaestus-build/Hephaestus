import {
	CircleAlertIcon,
	CircleDashedIcon,
	KeyRoundIcon,
	PlugZapIcon,
	WebhookOffIcon,
} from "lucide-react";
import type * as React from "react";

import type { ConnectionDetail } from "@/api/types.gen";
import { DocLink } from "@/components/common/DocLink";
import { Alert, AlertDescription, AlertRegion, AlertTitle } from "@/components/ui/alert";

import type { ConnectionState } from "./sync-format";

const WEBHOOK_FAILURE = {
	CONNECTION_ERROR:
		"GitLab could not complete the request. Check the latest webhook event in GitLab. Ask your instance operator to check the webhook address and certificate chain, then test the webhook again.",
	HTTP_ERROR:
		"The webhook endpoint returned an unsuccessful HTTP status. Check the status in the latest GitLab webhook event and ask your instance operator to check the receiver. Then test the webhook again.",
} satisfies Record<NonNullable<ConnectionDetail["webhookFailure"]>, string>;

interface StateCopy {
	icon: React.ReactNode;
	title: string;
	/** Written per state, and phrased around what the reader does next rather than what the enum is. */
	describe: (displayName: string) => string;
	variant: "default" | "warning";
}

/**
 * What each non-ACTIVE connection state means, in the admin's terms. Lowercasing the wire enum yields
 * machine tokens dressed as sentences ("Slack is uninstalled.") that name the state but explain
 * neither why sync stopped nor what to do, so every blocking state gets written copy and a next action.
 *
 * ACTIVE is absent: the lookup returning `undefined` is what makes {@link WorkspaceConnectionStateNotice}
 * render nothing for the steady state.
 */
const STATE_COPY: Partial<Record<ConnectionState, StateCopy>> = {
	PENDING: {
		icon: <CircleDashedIcon />,
		title: "Finishing setup",
		describe: (name) => `${name} is not live yet. Sync controls unlock once setup completes.`,
		// Benign and self-resolving — no action is owed, so this must not shout.
		variant: "default",
	},
	SUSPENDED: {
		icon: <CircleAlertIcon />,
		title: "Syncing is paused",
		describe: (name) =>
			`${name} was suspended by the provider, so nothing is syncing. Reconnect to resume.`,
		variant: "warning",
	},
	UNINSTALLED: {
		icon: <PlugZapIcon />,
		title: "The app was removed",
		describe: (name) =>
			`${name} was uninstalled from this workspace, so nothing is syncing. Reconnect to resume.`,
		variant: "warning",
	},
};

export interface WorkspaceConnectionStateNoticeProps {
	connectionState?: ConnectionState;
	/**
	 * When the stored credential was first found unreadable with the server's encryption key. Set on
	 * an ACTIVE connection as much as on any other, which is why it is not a state of its own: the
	 * connection is fine, the key that wrote its credential is gone.
	 */
	credentialsUnreadableSince?: Date | null;
	/**
	 * How this integration's credential gets replaced, as one sentence without a trailing period: the
	 * doors differ by provider, so a page that knows its provider names the one that exists, and the
	 * overview, which does not, points at the page.
	 */
	credentialRecovery?: string;
	/**
	 * The provider refused every webhook that Hephaestus tried to register, so new work arrives only with
	 * a sync. Only GitLab reports it.
	 */
	webhookUnavailable?: boolean;
	webhookFailure?: ConnectionDetail["webhookFailure"];
	/** The integration as the admin knows it — "Slack", "GitHub", "Outline". */
	displayName: string;
	className?: string;
}

/**
 * The one place a non-ACTIVE connection state is explained to an admin. Every integration renders it,
 * so a suspended Slack and a suspended Outline read identically. Severity tracks consequence:
 * SUSPENDED/UNINSTALLED mean sync is stopped, so they warn; PENDING resolves on its own and stays quiet.
 *
 * A credential the server's key cannot read is explained here too, on top of whatever state the
 * connection is in: it is the one condition that leaves a connection ACTIVE while everything that
 * needs its token fails, so it must be said wherever the state would be.
 *
 * The region waits for a connection that needs attention. It takes no space while the connection
 * is healthy.
 */
export function WorkspaceConnectionStateNotice({
	connectionState,
	credentialsUnreadableSince,
	credentialRecovery = "The connection’s page says how to replace it",
	webhookUnavailable = false,
	webhookFailure,
	displayName,
	className,
}: WorkspaceConnectionStateNoticeProps) {
	const copy = connectionState ? STATE_COPY[connectionState] : undefined;
	return (
		<AlertRegion className={className}>
			{credentialsUnreadableSince && (
				<Alert variant="warning">
					<KeyRoundIcon />
					<AlertTitle>The stored token cannot be read</AlertTitle>
					<AlertDescription>
						{`This server’s current keys cannot decrypt the stored ${displayName} token. That usually happens after a key change or after you restore the database under another key. Nothing that needs the token can run. ${credentialRecovery}. If the key was changed by mistake, ask your instance operator to `}
						<DocLink doc="unreadableCredential">restore the key that encrypted the token</DocLink>.
					</AlertDescription>
				</Alert>
			)}
			{copy && (
				<Alert variant={copy.variant} className={credentialsUnreadableSince ? "mt-3" : undefined}>
					{copy.icon}
					<AlertTitle>{copy.title}</AlertTitle>
					<AlertDescription>{copy.describe(displayName)}</AlertDescription>
				</Alert>
			)}
			{webhookFailure && !webhookUnavailable && connectionState === "ACTIVE" && (
				<Alert variant="warning" className={credentialsUnreadableSince ? "mt-3" : undefined}>
					<WebhookOffIcon />
					<AlertTitle>GitLab reported a failed webhook delivery</AlertTitle>
					<AlertDescription>{WEBHOOK_FAILURE[webhookFailure]}</AlertDescription>
				</Alert>
			)}
			{webhookUnavailable && (
				<Alert
					variant="warning"
					className={copy || credentialsUnreadableSince ? "mt-3" : undefined}
				>
					<WebhookOffIcon />
					<AlertTitle>New work shows only after a sync</AlertTitle>
					<AlertDescription>
						{`${displayName} refused the webhooks that Hephaestus registers, so changes show after the scheduled sync or Sync now. Give the token the Owner role on the group, or the Maintainer role on its projects. Hephaestus tries again every 6 hours.`}
					</AlertDescription>
				</Alert>
			)}
		</AlertRegion>
	);
}
