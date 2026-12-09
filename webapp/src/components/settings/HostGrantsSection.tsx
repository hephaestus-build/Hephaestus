import type { ReactNode } from "react";

import type { HostGrant } from "@tumaet/hephaestus-sdk/generated/types.gen";
import { HOST_KIND_LABELS } from "@/components/auth/host-kind";
import { QueryErrorAlert } from "@/components/common/QueryErrorAlert";
import { useNow } from "@/components/common/use-now";
import { Button } from "@/components/ui/button";
import { Skeleton } from "@/components/ui/skeleton";
import { formatDayTime, formatTime } from "@/lib/dates";

export type HostGrantsState =
	| { status: "loading" }
	| { status: "error"; error: unknown; pending: boolean; onRetry: () => void }
	| {
			status: "ready";
			/** Each is one editor that acts for one of the member's team projects. */
			grants: HostGrant[];
			/** The grants being revoked: each shows a spinner and blocks a repeat click. */
			revokingIds: ReadonlySet<string>;
			onRevoke: (grantId: string) => void;
			/** A later read failed: the list shown is the last one that loaded, and it may be out of date. */
			refreshError?: { error: unknown; pending: boolean; onRetry: () => void };
	  };

export interface HostGrantsSectionProps {
	state: HostGrantsState;
}

const HEADING_ID = "host-grants-heading";

/**
 * Gives focus to the section's heading when a Revoke that has it leaves with its row, instead of to the
 * page. Declared outside the component, so the cleanup runs only when the button goes.
 */
function keepFocusInSection(button: HTMLButtonElement | null) {
	return () => {
		if (button !== null && button === document.activeElement) {
			document.getElementById(HEADING_ID)?.focus();
		}
	};
}

/** The member's connected editors, each with Revoke: the reverse of approving it on the `/pair` page. */
export function HostGrantsSection({ state }: HostGrantsSectionProps) {
	const now = useNow();
	let body: ReactNode;
	if (state.status === "loading") {
		body = (
			<div
				className="space-y-3"
				role="list"
				aria-busy="true"
				aria-label="Loading connected editors…"
			>
				<div
					role="listitem"
					className="flex items-center justify-between gap-4 rounded-lg border p-4"
				>
					<div className="space-y-1.5">
						<Skeleton className="h-4 w-48" />
						<Skeleton className="h-3 w-64" />
					</div>
					<Skeleton className="h-7 w-16" />
				</div>
			</div>
		);
	} else if (state.status === "error") {
		body = (
			<QueryErrorAlert
				error={state.error}
				title="We could not load your connected editors"
				pending={state.pending}
				onRetry={state.onRetry}
			/>
		);
	} else if (state.grants.length === 0) {
		body = <p className="text-sm text-muted-foreground">No editor is connected.</p>;
	} else {
		body = (
			<div className="space-y-3" role="list" aria-labelledby={HEADING_ID}>
				{state.grants.map((grant) => {
					const label = `${HOST_KIND_LABELS[grant.hostKind]} for ${grant.team.name}`;
					// The list holds open grants only, but one can end while the page stays open.
					const ended = now >= grant.expiresAt.getTime();
					return (
						<div
							key={grant.grantId}
							role="listitem"
							aria-label={label}
							className="flex items-center justify-between gap-4 rounded-lg border p-4"
						>
							<div className="min-w-0">
								<p className="truncate text-sm font-medium">{label}</p>
								<p className="text-xs text-muted-foreground">
									{grant.workspace.name} · connected {formatDayTime(grant.issuedAt, new Date(now))}{" "}
									· {ended ? "ended" : "ends"} at {formatTime(grant.expiresAt)}
								</p>
							</div>
							{!ended && (
								<Button
									ref={keepFocusInSection}
									variant="outline"
									size="sm"
									pending={state.revokingIds.has(grant.grantId)}
									onClick={() => {
										state.onRevoke(grant.grantId);
									}}
									aria-label={`Revoke ${label}`}
								>
									Revoke
								</Button>
							)}
						</div>
					);
				})}
			</div>
		);
	}

	const refreshError = state.status === "ready" ? state.refreshError : undefined;
	return (
		<section className="space-y-4" aria-labelledby={HEADING_ID}>
			<div className="space-y-1">
				{/* Takes focus when the control that had it leaves with its row. */}
				<h2 id={HEADING_ID} tabIndex={-1} className="text-xl font-semibold">
					Connected editors
				</h2>
				<p className="text-sm text-muted-foreground">
					Editors, such as the Figma plugin, that can submit work to one of your team projects and
					show its reviews. Each connection ends after 60 minutes. Revoke ends it now.
				</p>
			</div>
			{refreshError && (
				<QueryErrorAlert
					error={refreshError.error}
					title="We could not refresh your connected editors"
					pending={refreshError.pending}
					onRetry={refreshError.onRetry}
				/>
			)}
			{body}
		</section>
	);
}
