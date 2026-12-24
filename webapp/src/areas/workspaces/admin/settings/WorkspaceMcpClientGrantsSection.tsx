import { useId } from "react";

import { QueryErrorAlert } from "@/components/common/QueryErrorAlert";
import { Button } from "@/components/ui/button";
import { Item, ItemActions, ItemContent, ItemDescription, ItemTitle } from "@/components/ui/item";
import { Skeleton } from "@/components/ui/skeleton";
import { formatDate, formatDateTime } from "@/lib/dates";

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
	grants?: McpClientGrantView[];
	loading?: boolean;
	/** Why the list could not be read. */
	loadError?: unknown;
	/** Why the last disconnection failed. */
	revokeError?: unknown;
	/** The grant whose disconnection is in flight. */
	revokingId?: string;
	onRetry: () => void;
	pending: boolean;
	onRevoke: (grantId: string) => void;
}

/** What the scopes let a client do. Changing practices includes reading them; drafting plans does not. */
function allowedWords(scopes: string[]) {
	const words = [];
	if (scopes.includes("practices:write")) {
		words.push("Reads and changes the practice configuration");
	} else if (scopes.includes("practices:read")) {
		words.push("Reads the practice configuration");
	}
	if (scopes.includes("plans:read")) {
		words.push("Reads plans");
	}
	if (scopes.includes("plans:draft")) {
		words.push("Drafts plans");
	}
	return words.join(". ");
}

/** The MCP clients that admins connected to this workspace, which an admin can disconnect (ADR 0110). */
export function WorkspaceMcpClientGrantsSection({
	grants,
	loading = false,
	loadError,
	revokeError,
	revokingId,
	onRetry,
	pending,
	onRevoke,
}: WorkspaceMcpClientGrantsSectionProps) {
	const id = useId();
	return (
		<section aria-labelledby={`${id}-heading`}>
			<h2 id={`${id}-heading`} className="text-lg font-semibold">
				Connected MCP clients
			</h2>
			<p className="mb-4 max-w-2xl text-sm text-muted-foreground">
				Programs such as Claude Code that an admin connected to this workspace. Disconnecting one
				ends its access at once.
			</p>
			<div className="space-y-3">
				{loading && (
					<ul className="rounded-xl border bg-card" aria-busy="true" aria-hidden="true">
						<Item render={<li />} variant="row">
							<ItemContent>
								<Skeleton className="h-4 w-32" />
								<Skeleton className="h-3 w-56" />
							</ItemContent>
							<ItemActions>
								<Skeleton className="h-8 w-24" />
							</ItemActions>
						</Item>
					</ul>
				)}
				{loadError !== undefined && (
					<QueryErrorAlert
						error={loadError}
						title="We could not load the connected clients"
						pending={pending}
						onRetry={onRetry}
					/>
				)}
				{revokeError !== undefined && (
					<QueryErrorAlert error={revokeError} title="We could not disconnect the client" />
				)}
				{grants?.length === 0 && (
					<p className="text-sm text-muted-foreground">No client is connected.</p>
				)}
				{grants !== undefined && grants.length > 0 && (
					<ul className="rounded-xl border bg-card">
						{grants.map((grant) => (
							<Item key={grant.id} render={<li />} variant="row">
								<ItemContent>
									<ItemTitle>{grant.clientHost}</ItemTitle>
									{/* Outside the clamped description, so a long name never hides what the client may do. */}
									<p className="text-sm font-medium">{allowedWords(grant.scopes)}</p>
									<ItemDescription>
										Calls itself {grant.clientName}. Allowed by {grant.approvedBy}
										{grant.approvedAt === undefined ? "" : ` on ${formatDate(grant.approvedAt)}`}.
									</ItemDescription>
									{/* Outside the clamped description, so a long name never hides when the access ends. */}
									<p className="text-sm text-muted-foreground">
										{grant.lastUsedAt !== undefined &&
											`Last used ${formatDateTime(grant.lastUsedAt)}. `}
										Lapses on {formatDate(grant.expiresAt)} if unused.
										{grant.passkeyBacked && " Confirmed with a passkey."}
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
					</ul>
				)}
			</div>
		</section>
	);
}
