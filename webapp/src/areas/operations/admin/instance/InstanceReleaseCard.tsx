import { cn } from "cn";
import { InfoIcon, PackageIcon, RefreshCwIcon, TriangleAlertIcon } from "lucide-react";
import type { ReactNode } from "react";
import { definitionFor } from "@/components/common/status-def";

import type { ReleaseStatus } from "@/api/types.gen";
import { FOCUS_RING } from "@/components/common/focus";
import { OutboundMark } from "@/components/common/outbound-link";
import { QueryErrorAlert } from "@/components/common/QueryErrorAlert";
import { RelativeTime } from "@/components/common/RelativeTime";
import { StatusBadge } from "@/components/common/StatusBadge";
import { useNow } from "@/components/common/use-now";
import { Alert, AlertDescription, AlertTitle } from "@/components/ui/alert";
import { Button } from "@/components/ui/button";
import {
	Card,
	CardAction,
	CardContent,
	CardDescription,
	CardHeader,
	CardTitle,
} from "@/components/ui/card";
import { Collapsible, CollapsibleContent, CollapsibleTrigger } from "@/components/ui/collapsible";
import { Skeleton } from "@/components/ui/skeleton";
import { asDate } from "@/lib/dates";
import { docUrl } from "@/lib/docs-url";
import { hasText } from "@/lib/text";
import type { RefreshFailure } from "@/runtime/tanstack-query/infinite-list";

import {
	RELEASE_CHECK_FAILURE_LABELS,
	RELEASE_CHECK_STATUS_DEFS,
} from "./release-check-status-defs";

const RELEASES_URL = "https://github.com/hephaestus-build/Hephaestus/releases";

export type ReleaseCheckRequest =
	| { status: "idle" | "pending" | "success" }
	| { status: "error"; error: unknown };

export type InstanceReleaseCardState =
	| { status: "loading" }
	| { status: "error"; error: unknown; pending: boolean; onRetry: () => void }
	| {
			status: "ready";
			release: ReleaseStatus;
			/** Set when the latest read failed, so `release` is the last known answer, not current. */
			refreshFailure?: RefreshFailure;
			check: ReleaseCheckRequest;
			onCheck: () => void;
	  };

export interface InstanceReleaseCardProps {
	state: InstanceReleaseCardState;
}

function ExternalLink({ href, children }: { href: string; children: ReactNode }) {
	return (
		<a
			href={href}
			target="_blank"
			rel="noopener noreferrer"
			className={cn(
				"inline-flex items-center gap-1 rounded-xs underline underline-offset-4",
				FOCUS_RING,
			)}
		>
			{children}
			<OutboundMark />
		</a>
	);
}

function releaseLabel({ version, channel }: Pick<ReleaseStatus["running"], "version" | "channel">) {
	switch (channel) {
		case "RELEASE": {
			return `v${version}`;
		}
		case "COMMIT": {
			return `commit ${version.slice(0, 7)}`;
		}
		case "DEVELOPMENT": {
			return version;
		}
		// A channel that this build does not know: the version as the server names it.
		default: {
			return version;
		}
	}
}

function ReleaseHistory({ release }: { release: ReleaseStatus }) {
	if (release.history.length === 0) {
		return null;
	}
	return (
		<Collapsible>
			<CollapsibleTrigger render={<Button type="button" variant="quiet" size="sm" />}>
				Show release history
			</CollapsibleTrigger>
			<CollapsibleContent className="mt-2">
				<ul className="space-y-1.5">
					{release.history.map((entry) => (
						<li key={entry.id} className="flex min-w-0 items-center gap-2 text-sm">
							<span className="min-w-0 truncate font-mono">{releaseLabel(entry)}</span>
							{entry.revision !== undefined && (
								<span className="shrink-0 text-xs text-muted-foreground">
									revision {entry.revision}
								</span>
							)}
							<RelativeTime
								value={entry.startedAt}
								className="ml-auto shrink-0 text-xs whitespace-nowrap"
							/>
						</li>
					))}
				</ul>
				<p className="mt-2 text-xs text-muted-foreground">
					Each rollout in {release.running.environment} that a server read appears once, with its
					Kubernetes revision. A restart adds nothing, and a rollback adds an entry. A gap in the
					revisions is a rollout that no server read.
					{release.history.some((entry) => entry.revision === undefined) &&
						" An entry without a revision is a server start that could not read its rollout. Each such start adds an entry."}
				</p>
			</CollapsibleContent>
		</Collapsible>
	);
}

function CheckSummary({ release }: { release: ReleaseStatus }) {
	const { description } = definitionFor(RELEASE_CHECK_STATUS_DEFS, release.status);
	const checked = <RelativeTime value={release.lastSuccess} fallback="at an unknown time" />;
	switch (release.status) {
		case "CURRENT": {
			return (
				<>
					{description} Checked {checked}.
				</>
			);
		}
		case "UPDATE_AVAILABLE": {
			return (
				<>
					{description}
					{release.latest ? (
						<>
							{" "}
							v{release.latest.version} was published{" "}
							<RelativeTime value={release.latest.publishedAt} />. Checked {checked}.
						</>
					) : null}
				</>
			);
		}
		case "FAILED": {
			return (
				<>
					{description}
					{hasText(release.failure) ? (
						<>
							{" "}
							{definitionFor(
								RELEASE_CHECK_FAILURE_LABELS,
								release.failure,
								"The check failed",
							)}{" "}
							<RelativeTime value={release.lastAttempt} fallback="at an unknown time" />
							{release.nextCheck ? (
								<>
									. Next automatic check <RelativeTime value={release.nextCheck} upcoming />
								</>
							) : null}
							.
						</>
					) : null}
					{release.latest ? (
						<>
							{" "}
							The last completed check, {checked}, found v{release.latest.version}.
						</>
					) : null}
				</>
			);
		}
		case "NEVER_CHECKED": {
			return <>{description} The first check runs a minute after the server starts.</>;
		}
		case "DISABLED": {
			return (
				<>
					{description} Set <code>HEPHAESTUS_RELEASE_CHECK_ENABLED=true</code> to resume, or compare
					with the <ExternalLink href={RELEASES_URL}>published releases</ExternalLink> yourself.
				</>
			);
		}
		case "NOT_APPLICABLE": {
			return description;
		}
		// A status that this build does not know: its words say so, with nothing else to add.
		default: {
			return description;
		}
	}
}

function migrationNote(schemaMigrations: boolean | undefined): string {
	if (schemaMigrations === true) {
		return "Includes schema migrations: back up before upgrading and read the migration guide.";
	}
	if (schemaMigrations === false) {
		return "No schema migrations in this release. Releases in between may still carry some.";
	}
	return "Read the release notes for migrations and operator actions before upgrading.";
}

/** A failed or never-performed check is never folded into "up to date"; the server's verdict is shown as is. */
export function InstanceReleaseCard({ state }: InstanceReleaseCardProps) {
	const now = useNow();
	const release = state.status === "ready" ? state.release : undefined;
	const def = release ? definitionFor(RELEASE_CHECK_STATUS_DEFS, release.status) : undefined;
	const retryUntil = asDate(release?.retryUntil);
	const rateLimited = retryUntil !== undefined && retryUntil.getTime() > now;
	const checking = state.status === "ready" && state.check.status === "pending";
	const canCheck =
		release !== undefined && release.status !== "DISABLED" && release.status !== "NOT_APPLICABLE";

	let announcement = "";
	if (state.status === "ready" && def) {
		if (state.check.status === "pending") {
			announcement = "Checking for a newer release";
		} else if (state.check.status === "success") {
			announcement = def.label;
		}
	}

	return (
		<Card>
			<CardHeader>
				<CardTitle className="flex items-center gap-2">
					<PackageIcon className="size-4 text-muted-foreground" aria-hidden />
					Release
				</CardTitle>
				<CardDescription>
					What this server runs, and whether a newer release is published.
				</CardDescription>
				{canCheck && state.status === "ready" && (
					<CardAction>
						<Button
							pending={checking}
							variant="outline"
							size="sm"
							disabled={checking || rateLimited}
							onClick={state.onCheck}
						>
							<RefreshCwIcon aria-hidden />
							{checking ? "Checking…" : "Check now"}
						</Button>
					</CardAction>
				)}
			</CardHeader>
			<CardContent className="space-y-3">
				{/* Mounted empty so the role exists before a message (ARIA22); the visible copy cannot be
				    the live region because its relative times re-render every tick. */}
				<p role="status" aria-live="polite" className="sr-only">
					{announcement}
				</p>
				<ReleaseBody state={state} />
			</CardContent>
		</Card>
	);
}

function ReleaseBody({ state }: InstanceReleaseCardProps) {
	if (state.status === "loading") {
		return (
			<div className="space-y-2">
				<Skeleton className="h-6 w-56" />
				<Skeleton className="h-4 w-full" />
				<Skeleton className="h-4 w-2/3" />
			</div>
		);
	}
	if (state.status === "error") {
		return (
			<QueryErrorAlert
				title="Release information is unavailable"
				error={state.error}
				pending={state.pending}
				onRetry={state.onRetry}
			/>
		);
	}
	const { release } = state;
	const { latest } = release;
	const newer = latest !== undefined && release.status === "UPDATE_AVAILABLE";
	return (
		<>
			{state.refreshFailure !== undefined && (
				<QueryErrorAlert title="Release information may be out of date" {...state.refreshFailure} />
			)}
			<div className="flex flex-wrap items-center gap-2">
				<StatusBadge def={definitionFor(RELEASE_CHECK_STATUS_DEFS, release.status)} />
				<span className="font-mono text-sm">{releaseLabel(release.running)}</span>
			</div>

			<p className="text-sm">
				Running in <span className="font-medium">{release.running.environment}</span>
				{release.runningSince !== undefined && (
					<>
						, started <RelativeTime value={release.runningSince} />
					</>
				)}
				.
			</p>

			<p className="text-sm text-muted-foreground">
				<CheckSummary release={release} />
			</p>

			{newer && (
				<Alert variant={latest.schemaMigrations === true ? "warning" : "default"}>
					{latest.schemaMigrations === true ? <TriangleAlertIcon /> : <InfoIcon />}
					<AlertTitle>v{latest.version}</AlertTitle>
					<AlertDescription>
						<p>{migrationNote(latest.schemaMigrations)}</p>
						<p className="flex flex-wrap gap-x-4">
							<ExternalLink href={latest.notesUrl}>Release notes</ExternalLink>
							<ExternalLink href={docUrl("upgradeGuide")}>Upgrade guide</ExternalLink>
						</p>
					</AlertDescription>
				</Alert>
			)}

			{state.check.status === "error" && (
				<QueryErrorAlert title="We could not check for updates" error={state.check.error} />
			)}

			<Collapsible>
				<CollapsibleTrigger render={<Button type="button" variant="quiet" size="sm" />}>
					Show deployment identity
				</CollapsibleTrigger>
				<CollapsibleContent className="mt-2">
					<dl className="grid gap-x-4 gap-y-1 text-sm sm:grid-cols-[auto_1fr]">
						<dt className="text-muted-foreground">Environment</dt>
						<dd className="font-mono break-all">{release.running.environment}</dd>
						<dt className="text-muted-foreground">Version</dt>
						<dd className="font-mono break-all">{release.running.version}</dd>
						<dt className="text-muted-foreground">Commit</dt>
						<dd className="font-mono break-all">{release.running.commit ?? "not reported"}</dd>
						<dt className="text-muted-foreground">Image</dt>
						<dd className="font-mono break-all">{release.running.image ?? "not reported"}</dd>
						<dt className="text-muted-foreground">Roles</dt>
						<dd>{release.running.roles.map((role) => role.toLowerCase()).join(", ")}</dd>
					</dl>
					<p className="mt-2 text-xs text-muted-foreground">
						Reported by this server from its release lock, not observed from the container. Other
						roles report their own identity under <code>release</code> in{" "}
						<code>/actuator/info</code>.
					</p>
				</CollapsibleContent>
			</Collapsible>

			<ReleaseHistory release={release} />
		</>
	);
}
