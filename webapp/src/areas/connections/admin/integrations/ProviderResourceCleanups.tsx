import { Link } from "@tanstack/react-router";
import { ShieldAlertIcon } from "lucide-react";
import { useState } from "react";
import { LoadingRegion } from "@/components/ui/loading-region";
import type { PanelState } from "@/lib/panel-state";

import type { ProviderResourceCleanup } from "@/api/types.gen";
import { setupSource, needsManualTokenRevocation } from "@/areas/connections/lib/settings";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { definitionFor, isKnownValue } from "@/components/patterns/status/status-def";
import { Alert, AlertDescription, AlertTitle } from "@/components/ui/alert";
import { Button } from "@/components/ui/button";
import { Card, CardContent, CardDescription, CardHeader, CardTitle } from "@/components/ui/card";
import { Checkbox } from "@/components/ui/checkbox";
import {
	Dialog,
	DialogContent,
	DialogDescription,
	DialogFooter,
	DialogHeader,
	DialogTitle,
} from "@/components/ui/dialog";
import { Field, FieldLabel } from "@/components/ui/field";
import { Skeleton } from "@/components/ui/skeleton";
import { SourceLabel } from "@/integrations/items/SourceLabel";
import { DETAIL_ROUTE } from "@/lib/provider/integration-routes";

const RESOURCE_LABELS: Record<ProviderResourceCleanup["resourceType"], string> = {
	INSTALLATION: "App installation",
	GROUP_HOOK: "Group webhook",
	PROJECT_HOOK: "Project webhook",
	BOT_TOKEN: "Bot token",
	BOT_USER: "Bot user",
	SUBSCRIPTION: "Webhook subscription",
	REGISTRATION: "Unconfirmed registration",
};

const STATE_COPY: Record<ProviderResourceCleanup["state"], string> = {
	REGISTERING:
		"The provider may still finish creating this resource. Its outcome needs confirmation.",
	PENDING: "Removal is waiting to run. This resource cannot be reused yet.",
	CHECKING: "Hephaestus is checking whether the old resource is still owned and present.",
	CONFIRMATION_REQUIRED:
		"Removal may still finish after an earlier timeout. An instance admin must confirm the old operation is complete before reuse.",
	DISPATCHING:
		"The removal request may have reached the provider. Hephaestus is waiting for its result.",
	AWAITING_CONFIRMATION:
		"The provider has not confirmed that removal is complete. Use a distinct resource when reconnecting.",
	NEEDS_AUTHORIZATION:
		"Hephaestus cannot verify removal with the available credentials. An instance admin must check at the provider.",
};

const REVOKE_IN_GITLAB =
	"First check that no workspace uses this token. Then open the group or project of the token in GitLab, go to Settings → Access tokens and revoke it there.";

const ACCESS_TOKEN_COPY: Record<ProviderResourceCleanup["state"], string> = {
	REGISTERING: STATE_COPY.REGISTERING,
	PENDING:
		"This token still works. Hephaestus revokes it once no webhook removal needs it, and not while silent mode is on.",
	CHECKING: "Hephaestus is asking GitLab whether this token still works.",
	DISPATCHING: "Hephaestus asked GitLab to revoke this token and waits for the answer.",
	AWAITING_CONFIRMATION: `GitLab has not confirmed that this token is revoked, so it can still work. ${REVOKE_IN_GITLAB}`,
	CONFIRMATION_REQUIRED: `GitLab has not confirmed that this token is revoked, so it can still work. ${REVOKE_IN_GITLAB}`,
	NEEDS_AUTHORIZATION: `Hephaestus could not revoke this token, so it can still work. ${REVOKE_IN_GITLAB}`,
};

/** A GitLab token is one that a person made, and not one that an app of Hephaestus got. */
function wordsOf({ kind, resourceType, state }: ProviderResourceCleanup) {
	return needsManualTokenRevocation(kind, resourceType)
		? { label: "Access token", state: ACCESS_TOKEN_COPY[state] }
		: { label: RESOURCE_LABELS[resourceType], state: STATE_COPY[state] };
}

/** Why a removal has no release button here. */
const RELEASE_UNAVAILABLE_COPY = {
	REGISTERING:
		"Wait for the authorization or registration to finish before confirming its outcome.",
	AT_CONNECTION:
		"Confirm that removal is complete, then release the block in connection administration.",
	INSTANCE_ADMIN_ONLY:
		"An instance admin can release the block after confirming removal is complete.",
} satisfies Record<Exclude<ProviderResourceCleanup["release"], "AVAILABLE">, string>;

export interface ProviderResourceCleanupsProps {
	state: PanelState<{ cleanups: ProviderResourceCleanup[] }>;
	onRelease: (cleanup: ProviderResourceCleanup) => Promise<void>;
	page?: number;
	totalPages?: number;
	onPageChange?: (page: number) => void;
}

export function ProviderResourceCleanups({
	state,
	onRelease,
	page = 0,
	totalPages = 1,
	onPageChange,
}: ProviderResourceCleanupsProps) {
	const cleanups = state.status === "ready" ? state.cleanups : [];
	const isLoading = state.status === "loading";
	const [selectedId, setSelectedId] = useState<string>();
	const selected = cleanups.find(({ id, release }) => id === selectedId && release === "AVAILABLE");
	return (
		<Card>
			<CardHeader>
				<CardTitle>Provider resource cleanup</CardTitle>
				<CardDescription>
					An old webhook, token or app installation stays blocked while its removal is uncertain.
					Reconnecting can use a fresh one.
				</CardDescription>
			</CardHeader>
			<CardContent className="space-y-4">
				{state.status === "error" && (
					<QueryErrorAlert
						error={state.error}
						title="We could not load provider resource cleanup"
						pending={state.pending}
						onRetry={state.onRetry}
					/>
				)}
				{isLoading ? (
					<LoadingRegion label="Loading provider resource cleanup">
						<div className="space-y-3">
							<Skeleton className="h-20" />
							<Skeleton className="h-20" />
						</div>
					</LoadingRegion>
				) : (
					<>
						{cleanups.length === 0 && state.status === "ready" && (
							<p className="text-sm text-muted-foreground">Nothing waits for cleanup.</p>
						)}
						{cleanups.map((cleanup) => {
							const words = wordsOf(cleanup);
							const detail = isKnownValue(DETAIL_ROUTE, cleanup.kind)
								? DETAIL_ROUTE[cleanup.kind]
								: undefined;
							const unavailable = definitionFor(
								RELEASE_UNAVAILABLE_COPY,
								cleanup.release,
								undefined,
							);
							return (
								<Alert key={cleanup.id} variant="warning">
									<ShieldAlertIcon />
									<AlertTitle>{words.label}</AlertTitle>
									<AlertDescription className="space-y-2">
										<SourceLabel source={setupSource(cleanup.kind)} />
										<p>{words.state}</p>
										{cleanup.replacementInUse && (
											<p>
												A connection is using a different resource while this removal stays open.
											</p>
										)}
										<p className="font-mono text-xs break-all">
											{[cleanup.origin, cleanup.parentId, cleanup.resourceId]
												.filter(Boolean)
												.join(" · ")}
										</p>
										{cleanup.resourceType === "BOT_USER" && (
											<p>
												A replacement token for the same bot user is also blocked. Token revocation
												can affect that bot’s memberships.
											</p>
										)}
										{cleanup.owners.map((owner) =>
											detail === undefined ? (
												<p key={`${owner.workspaceSlug}/${owner.connectionId}`}>
													Workspace {owner.workspaceSlug}, connection {owner.connectionId}
												</p>
											) : (
												<Link
													key={`${owner.workspaceSlug}/${owner.connectionId}`}
													to={detail}
													params={{ workspaceSlug: owner.workspaceSlug }}
													search={{
														connectionId: owner.connectionId,
														cleanupConnection: owner.connectionId,
													}}
													className="block underline"
												>
													Open connection administration{" "}
													<span className={cleanup.owners.length === 1 ? "sr-only" : undefined}>
														for {owner.workspaceSlug}, connection {owner.connectionId}
													</span>
												</Link>
											),
										)}
										{cleanup.release === "AVAILABLE" ? (
											<Button variant="outline" size="sm" onClick={() => setSelectedId(cleanup.id)}>
												Confirm removal
											</Button>
										) : (
											unavailable !== undefined && <p>{unavailable}</p>
										)}
									</AlertDescription>
								</Alert>
							);
						})}
					</>
				)}
				{totalPages > 1 && onPageChange && (
					<div className="flex items-center justify-between gap-3">
						<Button
							variant="outline"
							disabled={page === 0 || isLoading}
							onClick={() => onPageChange(page - 1)}
						>
							Previous
						</Button>
						<p className="text-sm text-muted-foreground">
							Page {page + 1} of {totalPages}
						</p>
						<Button
							variant="outline"
							disabled={page + 1 >= totalPages || isLoading}
							onClick={() => onPageChange(page + 1)}
						>
							Next
						</Button>
					</div>
				)}
			</CardContent>
			{selected && (
				<ReleaseConfirmation
					key={selected.id}
					cleanup={selected}
					onClose={() => setSelectedId(undefined)}
					onRelease={onRelease}
				/>
			)}
		</Card>
	);
}

function ReleaseConfirmation({
	cleanup,
	onClose,
	onRelease,
}: {
	cleanup: ProviderResourceCleanup;
	onClose: () => void;
	onRelease: (cleanup: ProviderResourceCleanup) => Promise<void>;
}) {
	const [confirmed, setConfirmed] = useState(false);
	const [request, setRequest] = useState<
		{ status: "idle" | "pending" } | { status: "error"; error: unknown }
	>({ status: "idle" });
	const pending = request.status === "pending";
	async function release() {
		if (pending) {
			return;
		}
		setRequest({ status: "pending" });
		try {
			await onRelease(cleanup);
			onClose();
		} catch (error_) {
			setRequest({ status: "error", error: error_ });
		}
	}
	return (
		<Dialog
			open
			onOpenChange={(open) => {
				if (!open && !pending) {
					onClose();
				}
			}}
		>
			<DialogContent>
				<DialogHeader>
					<DialogTitle>Allow this resource to be reused?</DialogTitle>
					<DialogDescription>
						Confirm at the provider that the old resource is gone and its removal can no longer
						affect a replacement. Releasing this block allows a connection to use that identity
						again.
					</DialogDescription>
				</DialogHeader>
				<div className="space-y-4">
					<SourceLabel source={setupSource(cleanup.kind)} />
					<p className="font-mono text-xs break-all">
						{[cleanup.origin, cleanup.parentId, cleanup.resourceId].filter(Boolean).join(" · ")}
					</p>
					<Field orientation="horizontal">
						<Checkbox checked={confirmed} onCheckedChange={setConfirmed} disabled={pending} />
						<FieldLabel>
							I confirmed that the old resource is gone and its removal is complete.
						</FieldLabel>
					</Field>
					{request.status === "error" && (
						<QueryErrorAlert error={request.error} title="We could not release this block" />
					)}
				</div>
				<DialogFooter>
					<Button variant="outline" onClick={onClose} disabled={pending}>
						Cancel
					</Button>
					<Button
						pending={pending}
						onClick={() => {
							void release();
						}}
						disabled={!confirmed || pending}
						aria-busy={pending}
					>
						Release block
					</Button>
				</DialogFooter>
			</DialogContent>
		</Dialog>
	);
}
