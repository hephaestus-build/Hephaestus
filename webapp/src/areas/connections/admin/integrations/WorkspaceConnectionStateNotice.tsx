import { KeyRoundIcon, PlugZapIcon, WebhookOffIcon } from "lucide-react";
import type * as React from "react";

import type { ConnectionDetail } from "@/api/types.gen";
import { DocLink } from "@/components/common/DocLink";
import { definitionFor } from "@/components/common/status-def";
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
}

/**
 * What each non-ACTIVE connection state means, in the admin's terms. Lowercasing the wire enum yields
 * machine tokens dressed as sentences ("Slack is uninstalled.") that name the state but explain
 * neither why sync stopped nor what to do, so every blocking state gets written copy and a next action.
 *
 * ACTIVE is absent: the lookup returning `undefined` is what makes {@link WorkspaceConnectionStateNotice}
 * render nothing for the steady state.
 */
const STATE_COPY: Readonly<Record<string, StateCopy>> = {
	UNINSTALLED: {
		icon: <PlugZapIcon />,
		title: "The app was removed",
		describe: (name) =>
			`${name} was uninstalled from this workspace, so nothing is syncing. Reconnect to resume.`,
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
	/** A stored webhook posts to another public address and no move was confirmed, so Hephaestus leaves it alone. */
	webhookAtOtherAddress?: boolean;
	webhookFailure?: ConnectionDetail["webhookFailure"];
	/** The integration as the admin knows it — "Slack", "GitHub", "Outline". */
	displayName: string;
	className?: string;
}

/**
 * The one place a non-ACTIVE connection state is explained to an admin. Every integration renders it,
 * so a removed Slack and a removed Outline read identically. Sync is stopped, so it warns.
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
	webhookAtOtherAddress = false,
	webhookFailure,
	displayName,
	className,
}: WorkspaceConnectionStateNoticeProps) {
	const copy =
		connectionState === undefined
			? undefined
			: definitionFor(STATE_COPY, connectionState, undefined);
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
				<Alert variant="warning" className={credentialsUnreadableSince ? "mt-3" : undefined}>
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
			{webhookAtOtherAddress && connectionState === "ACTIVE" && (
				<Alert variant="warning" className={credentialsUnreadableSince ? "mt-3" : undefined}>
					<WebhookOffIcon />
					<AlertDescription>
						{`The webhook sends its events to another address of Hephaestus, so Hephaestus does not change or replace it. If Hephaestus moved to this address, ask an instance admin to confirm the move. If it did not move and no other Hephaestus uses the webhook, delete it in ${displayName}.`}
					</AlertDescription>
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
