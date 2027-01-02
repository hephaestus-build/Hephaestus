import { Section } from "@/components/patterns/page/Section";
import { LoadingRegion } from "@/components/ui/loading-region";
import type { RetainedReadState } from "@/runtime/tanstack-query/retained-read";

import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { Button } from "@/components/ui/button";
import {
	ItemGroup,
	Item,
	ItemActions,
	ItemContent,
	ItemDescription,
	ItemTitle,
} from "@/components/ui/item";
import { Skeleton } from "@/components/ui/skeleton";
import { formatDate, formatTime } from "@/lib/dates";
import {
	effectiveMcpScopes,
	MCP_PERMISSIONS,
} from "@/modules/accounts/clients/shared/mcp-permissions";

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
	/** Why the last disconnection failed. */
	revokeError?: unknown;
	/** The grant whose disconnection is in flight. */
	revokingId?: string;
	onRevoke: (grantId: string) => void;
}

/** The MCP clients that admins connected to this workspace, which an admin can disconnect (ADR 0110). */
export function WorkspaceMcpClientGrantsSection({
	grants,
	state,
	revokeError,
	revokingId,
	onRevoke,
}: WorkspaceMcpClientGrantsSectionProps) {
	return (
		<Section
			size="lg"
			title="Connected MCP clients"
			description={grants.length > 0 ? "Disconnect ends this connection immediately." : undefined}
		>
			{state.status === "loading" && (
				<LoadingRegion label="Loading connected clients…">
					<ItemGroup variant="outline" render={<ul />}>
						<Item render={<li />} variant="row">
							<ItemContent>
								<Skeleton className="h-4 w-32" />
								<Skeleton className="h-3 w-56" />
							</ItemContent>
							<ItemActions>
								<Skeleton className="h-8 w-24" />
							</ItemActions>
						</Item>
					</ItemGroup>
				</LoadingRegion>
			)}
			{state.status === "error" && (
				<QueryErrorAlert
					error={state.error}
					title="We could not load the connected clients"
					pending={state.pending}
					onRetry={state.onRetry}
				/>
			)}
			{revokeError !== undefined && (
				<QueryErrorAlert error={revokeError} title="We could not disconnect the client" />
			)}
			{state.status === "ready" && state.refreshFailure && (
				<QueryErrorAlert
					title="We could not refresh the connected clients"
					{...state.refreshFailure}
				/>
			)}
			{state.status === "ready" && grants.length === 0 && (
				<p className="text-sm text-muted-foreground">No connected clients</p>
			)}
			{state.status === "ready" && grants.length > 0 && (
				<ItemGroup variant="outline" render={<ul />} className="max-w-3xl">
					{grants.map((grant, index) => (
						<Item key={grant.id} render={<li />} variant="row">
							<ItemContent>
								<div className="flex items-start justify-between gap-3">
									<div className="min-w-0">
										<ItemTitle>
											<bdi>{grant.clientHost}</bdi>
										</ItemTitle>
										<ItemDescription>
											Client name · <bdi>{grant.clientName}</bdi>
										</ItemDescription>
									</div>
									<ItemActions>
										<Button
											pending={revokingId === grant.id}
											variant="outline"
											size="sm"
											disabled={revokingId !== undefined}
											focusableWhenDisabled
											aria-label={
												grants.length === 1
													? `Disconnect ${grant.clientHost}`
													: `Disconnect ${grant.clientHost}, connection ${index + 1} of ${grants.length}, approved by ${grant.approvedBy}`
											}
											onClick={() => onRevoke(grant.id)}
										>
											Disconnect
										</Button>
									</ItemActions>
								</div>
								<ul className="my-2 space-y-0.5">
									{effectiveMcpScopes(grant.scopes).map((scope) => (
										<li key={scope}>{MCP_PERMISSIONS[scope]?.label ?? scope}</li>
									))}
								</ul>
								<ItemDescription>
									Approved by <bdi>{grant.approvedBy}</bdi>
									{grant.approvedAt !== undefined && ` on ${formatDate(grant.approvedAt)}`}
									{grant.passkeyBacked && " · Verified with a passkey"}
								</ItemDescription>
								{grant.lastUsedAt !== undefined && (
									<ItemDescription>
										Last used {formatDate(grant.lastUsedAt)} at {formatTime(grant.lastUsedAt)}
									</ItemDescription>
								)}
								<ItemDescription>Expires {formatDate(grant.expiresAt)} if unused</ItemDescription>
							</ItemContent>
						</Item>
					))}
				</ItemGroup>
			)}
		</Section>
	);
}
