import { CircleAlertIcon, CircleCheckIcon, CircleDashedIcon, CircleSlashIcon } from "lucide-react";

import { Skeleton } from "@/components/ui/skeleton";
import { Spinner } from "@/components/ui/spinner";
import { presentation } from "@/integrations/items/presentation";
import { Button } from "~/components/common/Button";
import { ExternalLink } from "~/components/common/ExternalLink";
import { Notice } from "~/components/common/Notice";
import { SupportedSites } from "~/components/options/SupportedSites";
import { isolatedList } from "~/lib/isolate-text";
import type { SiteAccessEntry } from "~/shared/rpc";

export type SiteAccessState =
	| { status: "loading" }
	| { status: "error"; message: string; onRetry: () => void }
	| { status: "ready"; entries: SiteAccessEntry[] };

/** What became of the last grant or removal the reader started, for the one site it was about. */
export type SiteActivity =
	| { origin: string; status: "pending" }
	| { origin: string; status: "denied" }
	| { origin: string; status: "error"; message: string };

export interface SiteAccessListProps {
	state: SiteAccessState;
	activity?: SiteActivity;
	/** Where the reader manages their workspaces, for the empty state; nothing else links there. */
	webAppOrigin: string;
	/** Called from the click itself: Chrome grants access only inside a user gesture. */
	onGrant: (origin: string) => void;
	onRevoke: (origin: string) => void;
}

function host(origin: string): string {
	try {
		return new URL(origin).host;
	} catch {
		return origin;
	}
}

function SiteRow({
	entry,
	activity,
	onGrant,
	onRevoke,
}: {
	entry: SiteAccessEntry;
	activity: SiteActivity | undefined;
	onGrant: (origin: string) => void;
	onRevoke: (origin: string) => void;
}) {
	const pending = activity?.status === "pending";
	return (
		<li className="flex flex-col gap-2 p-3.5">
			<div className="flex flex-wrap items-center gap-x-3 gap-y-2">
				<div className="flex min-w-0 flex-1 basis-40 flex-col gap-1">
					<p className="text-sm font-medium break-all" dir="ltr">
						{host(entry.origin)}
					</p>
					{entry.sources.map(({ reference, workspaces }) => {
						const Mark = presentation(reference).mark;
						return (
							<p
								key={reference.origin.provider}
								className="flex items-start gap-1.5 text-xs wrap-anywhere text-muted-foreground"
							>
								{Mark && <Mark aria-hidden size={16} className="shrink-0 text-foreground" />}
								<span>
									<bdi>{reference.origin.name}</bdi> · used by {isolatedList(workspaces)}
								</span>
							</p>
						);
					})}
				</div>
				<div className="flex items-center gap-2">
					{entry.granted ? (
						<span className="flex items-center gap-1 text-xs font-medium text-success">
							<CircleCheckIcon aria-hidden className="size-3.5" />
							Allowed
						</span>
					) : (
						<span className="flex items-center gap-1 text-xs text-muted-foreground">
							<CircleDashedIcon aria-hidden className="size-3.5" />
							Not allowed
						</span>
					)}
					{entry.granted ? (
						<Button
							variant="outline"
							size="sm"
							disabled={pending}
							aria-label={`Remove access to ${entry.origin}`}
							onClick={() => onRevoke(entry.origin)}
						>
							{pending ? <Spinner /> : null}
							Remove
						</Button>
					) : (
						<Button
							size="sm"
							disabled={pending}
							aria-label={`Allow on ${entry.origin}`}
							onClick={() => onGrant(entry.origin)}
						>
							{pending ? <Spinner /> : null}
							Allow
						</Button>
					)}
				</div>
			</div>
			{activity?.status === "denied" ? (
				<p className="flex items-start gap-1.5 text-xs text-muted-foreground" role="status">
					<CircleSlashIcon aria-hidden className="mt-px size-3.5 shrink-0" />
					Chrome did not allow access, so nothing changed. Select Allow again to see the prompt.
				</p>
			) : null}
			{activity?.status === "error" ? (
				<p className="flex items-start gap-1.5 text-xs text-destructive" role="alert">
					<CircleAlertIcon aria-hidden className="mt-px size-3.5 shrink-0" />
					{activity.message}
				</p>
			) : null}
		</li>
	);
}

/**
 * The provider sites the reader's workspaces are connected to, each with its own grant. The
 * extension runs on a site only after this click, and stops the moment access is removed.
 */
export function SiteAccessList({
	state,
	activity,
	webAppOrigin,
	onGrant,
	onRevoke,
}: SiteAccessListProps) {
	if (state.status === "loading") {
		return (
			<div className="flex flex-col gap-2" aria-hidden>
				<Skeleton className="h-14 w-full" />
				<Skeleton className="h-14 w-full" />
			</div>
		);
	}
	if (state.status === "error") {
		return (
			<Notice
				icon={CircleAlertIcon}
				tone="destructive"
				title="We could not load sites"
				action={
					<Button variant="outline" size="sm" onClick={state.onRetry}>
						Retry
					</Button>
				}
			>
				{state.message}
			</Notice>
		);
	}
	if (state.entries.length === 0) {
		return (
			<Notice
				icon={CircleDashedIcon}
				title="No sites to allow yet"
				action={
					<ExternalLink href={webAppOrigin} allowedOrigin={webAppOrigin} button={{ size: "sm" }}>
						Open Hephaestus
					</ExternalLink>
				}
			>
				<SupportedSites />
				<p className="mt-1.5">
					Sites appear here when your workspace connects to one of these tools. Open Hephaestus to
					see your workspaces or ask to join one.
				</p>
			</Notice>
		);
	}
	return (
		<ul className="flex flex-col divide-y divide-border rounded-lg border border-border">
			{state.entries.map((entry) => (
				<SiteRow
					key={entry.origin}
					entry={entry}
					activity={activity?.origin === entry.origin ? activity : undefined}
					onGrant={onGrant}
					onRevoke={onRevoke}
				/>
			))}
		</ul>
	);
}
