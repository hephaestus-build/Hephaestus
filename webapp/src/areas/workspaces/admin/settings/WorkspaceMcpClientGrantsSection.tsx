import {
	SettingGroup,
	SettingRow,
	SettingSkeleton,
} from "@/components/patterns/forms/SettingGroup";
import type { RetainedReadState } from "@/runtime/tanstack-query/retained-read";

import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { Button } from "@/components/ui/button";
import { Collapsible, CollapsibleContent, CollapsibleSummary } from "@/components/ui/collapsible";
import { CopyButton } from "@/components/ui/copy-button";
import { formatDate, formatDateTime } from "@/lib/dates";
import { MCP_READ_DESCRIPTION } from "@/lib/mcp-permissions";

/** One connected MCP client, as the workspace's admins see it. */
export interface McpClientGrantView {
	id: string;
	clientHost: string;
	clientName: string;
	/** Who approved the client, as the members list names them. */
	approvedBy: string;
	scopes: string[];
	approvedAt?: Date;
	/** The approving admin confirmed with a passkey, as the workspace's admin passkey policy asked. */
	passkeyBacked: boolean;
	/** When the client last signed in, refreshed, or made a tool call that succeeded, to within an hour. */
	lastUsedAt?: Date;
	/** When the access lapses unless the client is used before then; each use moves it. */
	expiresAt: Date;
}

export interface WorkspaceMcpClientGrantsSectionProps {
	state: RetainedReadState;
	grants: McpClientGrantView[];
	address?: string;
	/** Why the last disconnection failed. */
	revokeError?: unknown;
	/** The grant whose disconnection is in flight. */
	revokingId?: string;
	onRevoke: (grantId: string) => void;
}

function ClientPermissions({ scopes }: { scopes: string[] }) {
	const canChange = scopes.includes("practices:write");
	const canPublish = scopes.includes("practices:publish");
	const publish = "Can publish and use practice versions";
	if (!canChange && !scopes.includes("practices:read")) {
		return <p>{canPublish ? publish : scopes.join(", ")}</p>;
	}

	return (
		<Collapsible>
			<CollapsibleSummary>
				Can read practices, members, reviews and feedback
				{canChange && ". Can change practices"}
				{canPublish && `. ${publish}`}
			</CollapsibleSummary>
			<CollapsibleContent>
				<p className="pb-2">{MCP_READ_DESCRIPTION}</p>
			</CollapsibleContent>
		</Collapsible>
	);
}

/** The MCP clients that admins connected to this workspace, which an admin can disconnect (ADR 0110). */
export function WorkspaceMcpClientGrantsSection({
	grants,
	address,
	state,
	revokeError,
	revokingId,
	onRevoke,
}: WorkspaceMcpClientGrantsSectionProps) {
	return (
		<SettingGroup
			title="Connected MCP clients"
			description="Disconnect a client to end access immediately. Reconnect it to change permissions."
		>
			{state.status === "loading" && <SettingSkeleton aria-busy="true" aria-hidden="true" />}
			{state.status === "error" && (
				<QueryErrorAlert
					error={state.error}
					title="Couldn’t load the connected clients"
					pending={state.pending}
					onRetry={state.onRetry}
				/>
			)}
			{revokeError !== undefined && (
				<QueryErrorAlert error={revokeError} title="Couldn’t disconnect the client" />
			)}
			{state.status === "ready" && state.refreshFailure && (
				<QueryErrorAlert title="Couldn’t refresh the connected clients" {...state.refreshFailure} />
			)}
			{state.status === "ready" && grants.length === 0 && (
				<p className="text-sm text-muted-foreground">No connected clients</p>
			)}
			{address !== undefined && (
				<SettingRow
					label="MCP address"
					description={<code className="wrap-anywhere">{address}</code>}
				>
					<CopyButton value={address} aria-label="Copy MCP address" />
				</SettingRow>
			)}
			{state.status === "ready" && grants.length > 0 && (
				<SettingGroup level={3} title="Clients" titleHidden list>
					{grants.map((grant) => (
						<SettingRow
							role="listitem"
							key={grant.id}
							label={grant.clientHost}
							description={
								<>
									<ClientPermissions scopes={grant.scopes} />
									<p>
										Name supplied by the client {grant.clientName}. Allowed by {grant.approvedBy}
										{grant.approvedAt === undefined ? "" : ` on ${formatDate(grant.approvedAt)}`}.
									</p>
									<p className="text-sm text-muted-foreground">
										{grant.lastUsedAt !== undefined &&
											`Last used ${formatDateTime(grant.lastUsedAt)}. `}
										Access expires on {formatDate(grant.expiresAt)} if unused.
										{grant.passkeyBacked && " Confirmed with a passkey."}
									</p>
								</>
							}
						>
							<Button
								pending={revokingId === grant.id}
								variant="outline"
								size="sm"
								disabled={revokingId !== undefined}
								focusableWhenDisabled
								aria-label={`Disconnect ${grant.clientHost}`}
								onClick={() => onRevoke(grant.id)}
							>
								Disconnect
							</Button>
						</SettingRow>
					))}
				</SettingGroup>
			)}
		</SettingGroup>
	);
}
