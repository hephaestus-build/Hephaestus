import { Section } from "@/components/patterns/page/Section";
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
import { formatDate, formatDateTime } from "@/lib/dates";
import { MCP_PERMISSIONS } from "@/lib/mcp-permissions";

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

/** A write grant includes read access even when the client asked only for write access. */
function allowedWords(scopes: string[]) {
	const included =
		scopes.includes("practices:write") && !scopes.includes("practices:read")
			? ["practices:read", ...scopes]
			: scopes;
	return included.map((scope) => MCP_PERMISSIONS[scope]?.label ?? scope).join(", ");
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
			description="Clients can request more permissions. Disconnecting ends access immediately for that connection only."
		>
			{state.status === "loading" && (
				<ItemGroup variant="outline" render={<ul />} aria-busy="true" aria-hidden="true">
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
				<ItemGroup variant="outline" render={<ul />}>
					{grants.map((grant) => (
						<Item key={grant.id} render={<li />} variant="row">
							<ItemContent>
								<ItemTitle>{grant.clientHost}</ItemTitle>
								{/* Outside the clamped description, so a long name never hides what the client may do. */}
								<p className="text-sm font-medium">{allowedWords(grant.scopes)}</p>
								<ItemDescription>
									<bdi>{grant.clientName}</bdi> (name supplied by the client). Approved by{" "}
									<bdi>{grant.approvedBy}</bdi>
									{grant.approvedAt === undefined ? "" : ` on ${formatDate(grant.approvedAt)}`}.
								</ItemDescription>
								{/* Outside the clamped description, so a long name never hides when the access ends. */}
								<p className="text-sm text-muted-foreground">
									{grant.lastUsedAt !== undefined &&
										`Last used ${formatDateTime(grant.lastUsedAt)}. `}
									Access expires on {formatDate(grant.expiresAt)} if unused.
									{grant.passkeyBacked && " Verified with a passkey."}
								</p>
							</ItemContent>
							<ItemActions>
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
							</ItemActions>
						</Item>
					))}
				</ItemGroup>
			)}
		</Section>
	);
}
