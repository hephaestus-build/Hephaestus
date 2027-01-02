import { Globe } from "lucide-react";
import { useState } from "react";
import { DescriptionList, DescriptionListRow } from "@/components/ui/description-list";
import { toolSource } from "@/domain/integrations/tools";

import type { PublicAddress } from "@/api/types.gen";
import { RelativeTime } from "@/components/patterns/content/RelativeTime";
import { DocLink } from "@/components/patterns/details/DocLink";
import { ConfirmDialog } from "@/components/patterns/forms/ConfirmDialog";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { definitionFor } from "@/components/patterns/status/status-def";
import { StatusBadge } from "@/components/patterns/status/StatusBadge";
import { Alert, AlertDescription, AlertRegion, AlertTitle } from "@/components/ui/alert";
import { Button } from "@/components/ui/button";
import { Card, CardContent, CardDescription, CardHeader, CardTitle } from "@/components/ui/card";
import { Skeleton } from "@/components/ui/skeleton";
import type { PanelState } from "@/lib/panel-state";
import type { RefreshFailure } from "@/runtime/tanstack-query/infinite-list";

import { PROVIDER_CHANGES_STATE_DEFS } from "./provider-changes-state-defs";

const githubName = toolSource("GITHUB").name;
const gitlabName = toolSource("GITLAB").name;
const slackName = toolSource("SLACK").name;
const outlineName = toolSource("OUTLINE").name;

export type PublicAddressCardState = PanelState<{
	address: PublicAddress;
	/** Set when the latest read failed, so `address` is the last known answer. */
	refreshFailure?: RefreshFailure;
}>;

/**
 * `move` and `resume` confirm the address: `move` when the data belongs to another one or to an unknown one. Both name
 * the address and the revision that the admin saw when the dialog opened.
 */
export type PublicAddressChange =
	| { action: "move" | "resume"; address: string; etag: string; oldAddress?: string }
	| { action: "hold" };

export type PublicAddressChangeOutcome =
	| { status: "confirmed" | "held" | "changed" }
	| { status: "unavailable"; action: PublicAddressChange["action"] };

export interface PublicAddressCardProps {
	state: PublicAddressCardState;
	outcome?: PublicAddressChangeOutcome;
	pending: boolean;
	onConfirm: (change: PublicAddressChange) => void;
}

const CHANGE_COPY = {
	move: {
		button: "This server moved here…",
		title: "Did this server move here?",
		confirm: "Confirm the move",
	},
	resume: {
		button: "Allow changes again…",
		title: "Allow changes again?",
		confirm: "Allow changes",
	},
	hold: {
		button: "Hold changes again…",
		title: "Hold changes again?",
		confirm: "Hold changes",
	},
} satisfies Record<
	PublicAddressChange["action"],
	{ button: string; title: string; confirm: string }
>;

/** A hold while changes are allowed, else the confirmation that allows them. */
function availableChange({
	state,
	configuredAddress,
	storedAddress,
	etag,
}: PublicAddress): PublicAddressChange {
	if (state === "ALLOWED") {
		return { action: "hold" };
	}
	if (storedAddress === configuredAddress) {
		return { action: "resume", address: configuredAddress, etag };
	}
	return { action: "move", address: configuredAddress, etag, oldAddress: storedAddress };
}

function changeDescription(change: PublicAddressChange): string {
	if (change.action === "hold") {
		return `Hephaestus will pause changes to webhooks and access tokens on ${githubName}, ${gitlabName}, ${slackName}, and ${outlineName} until an instance admin allows them again. Changes in progress can finish. This does not pause feedback.`;
	}
	return change.oldAddress === undefined
		? "Confirm only when no other server runs with this data. Hephaestus can replace webhooks and tokens that the other server used."
		: `Confirm only when the server at ${change.oldAddress} no longer runs. Hephaestus then replaces webhooks and tokens that it still uses.`;
}

/**
 * Which address the data belongs to, for an instance admin. A server at another address changes no webhook and no
 * token at a provider until an admin confirms the move. Instance console only: one address serves every workspace.
 */
export function PublicAddressCard({ state, outcome, pending, onConfirm }: PublicAddressCardProps) {
	return (
		<Card>
			<CardHeader>
				<CardTitle
					className="flex items-center gap-2"
					render={
						<h2>
							<Globe className="size-4 text-muted-foreground" aria-hidden />
							Public address of this server
						</h2>
					}
				/>
				<CardDescription>
					Hephaestus can update webhooks and tokens on {githubName}, {gitlabName}, {slackName}, and{" "}
					{outlineName} only at the address stored for this instance. Read{" "}
					<DocLink doc="newPublicAddress">how to move to a new address</DocLink>.
				</CardDescription>
			</CardHeader>
			<CardContent>
				{state.status === "loading" && <Skeleton className="h-24 rounded-lg" />}
				{state.status === "error" && (
					<QueryErrorAlert
						error={state.error}
						title="We could not load the public address"
						retrySubject="public address"
						pending={state.pending}
						onRetry={state.onRetry}
					/>
				)}
				{state.status === "ready" && (
					<ReadyAddress state={state} outcome={outcome} pending={pending} onConfirm={onConfirm} />
				)}
			</CardContent>
		</Card>
	);
}

function ReadyAddress({
	state: { address, refreshFailure },
	outcome,
	pending,
	onConfirm,
}: Omit<PublicAddressCardProps, "state"> & {
	state: Extract<PublicAddressCardState, { status: "ready" }>;
}) {
	const [confirming, setConfirming] = useState<PublicAddressChange | null>(null);
	const { configuredAddress, storedAddress, confirmedAt } = address;
	const def = definitionFor(PROVIDER_CHANGES_STATE_DEFS, address.state);
	const allowed = address.state === "ALLOWED";
	const change = availableChange(address);
	return (
		<div className="flex flex-col gap-4">
			{refreshFailure !== undefined && (
				<QueryErrorAlert
					title="This address may be out of date"
					retrySubject="public address"
					{...refreshFailure}
				/>
			)}
			<AlertRegion>
				{outcome !== undefined && !isOutdated(outcome, address) && (
					<ChangeOutcome outcome={outcome} />
				)}
			</AlertRegion>
			<div className="flex flex-col items-start gap-1">
				<StatusBadge def={def} />
				<p className="text-sm text-muted-foreground">{def.description}</p>
			</div>
			<DescriptionList variant="grid">
				<DescriptionListRow label="This server">
					<span className="font-mono">{configuredAddress}</span>
				</DescriptionListRow>
				<DescriptionListRow label="The data belongs to">
					{storedAddress === undefined ? (
						"Unknown"
					) : (
						<span className="font-mono">{storedAddress}</span>
					)}
					{confirmedAt !== undefined && (
						<div className="text-xs text-muted-foreground">
							Confirmed <RelativeTime value={confirmedAt} />
						</div>
					)}
				</DescriptionListRow>
			</DescriptionList>
			{!allowed && <WaitingChanges />}
			<div className="flex flex-wrap items-center justify-between gap-3 rounded-lg border p-3">
				<p className="text-sm text-muted-foreground">
					{allowed
						? "Pause changes to webhooks and tokens before you start a copy of this server."
						: "Allow changes only when no other server runs with this data."}
				</p>
				<Button
					type="button"
					variant="outline"
					pending={pending}
					onClick={() => setConfirming(change)}
				>
					{pending ? "Saving…" : CHANGE_COPY[change.action].button}
				</Button>
			</div>
			<ConfirmDialog
				subject={confirming}
				title={({ action }) => CHANGE_COPY[action].title}
				description={changeDescription}
				confirmLabel={({ action }) => CHANGE_COPY[action].confirm}
				confirmVariant={({ action }) => (action === "hold" ? "default" : "destructive")}
				onConfirm={onConfirm}
				onClose={() => setConfirming(null)}
			/>
		</div>
	);
}

function WaitingChanges() {
	return (
		<div className="text-sm">
			<p>While changes are on hold</p>
			<ul className="mt-1 list-disc space-y-1 ps-5 text-muted-foreground">
				<li>Hephaestus cannot create, replace, or remove webhooks.</li>
				<li>
					Hephaestus cannot replace {gitlabName} tokens or connect {slackName} workspaces.
				</li>
				<li>Hephaestus cannot ask {githubName} to resend missed events.</li>
				<li>
					Disconnecting ends access here immediately. Webhooks and tokens stay at the provider while
					changes are on hold. After 24 hours, Hephaestus may delete the credential needed for
					removal. If that happens, finish the removal under Settings, on the Cleanup tab.
				</li>
			</ul>
		</div>
	);
}

/** Whether a later read contradicts the success message, such as after another admin's decision. */
function isOutdated({ status }: PublicAddressChangeOutcome, { state }: PublicAddress): boolean {
	return (status === "confirmed" && state !== "ALLOWED") || (status === "held" && state !== "HELD");
}

function ChangeOutcome({ outcome }: { outcome: PublicAddressChangeOutcome }) {
	switch (outcome.status) {
		case "confirmed": {
			return (
				<Alert variant="success">
					<AlertTitle>Changes are allowed</AlertTitle>
					<AlertDescription>
						Hephaestus is processing pending changes in the background.
					</AlertDescription>
				</Alert>
			);
		}
		case "held": {
			return (
				<Alert variant="success">
					<AlertTitle>New hold started</AlertTitle>
					<AlertDescription>What was already sent is not undone.</AlertDescription>
				</Alert>
			);
		}
		case "changed": {
			return (
				<Alert variant="warning">
					<AlertTitle>The public address settings changed</AlertTitle>
					<AlertDescription>Check the state and both addresses before you decide.</AlertDescription>
				</Alert>
			);
		}
		case "unavailable": {
			return (
				<Alert variant="destructive">
					<AlertTitle>
						{outcome.action === "hold" ? "No new hold started" : "Nothing was confirmed"}
					</AlertTitle>
					<AlertDescription>
						Hephaestus could not record the change. Try again in a moment.
					</AlertDescription>
				</Alert>
			);
		}
	}
}
