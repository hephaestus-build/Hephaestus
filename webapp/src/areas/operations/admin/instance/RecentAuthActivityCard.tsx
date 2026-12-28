import { Link } from "@tanstack/react-router";
import { ArrowRight, ScrollText } from "lucide-react";
import type { ReactElement, ReactNode } from "react";
import type { PanelState } from "@/lib/panel-state";

import type { AuthActivity } from "@/api/types.gen";
import {
	eventLabel,
	eventSeverity,
	severityDotClass,
	severityScreenReaderPrefix,
} from "@/areas/operations/admin/audit/audit-format";
import { refLabel } from "@/areas/operations/admin/audit/ref-label";
import { RelativeTime } from "@/components/patterns/content/RelativeTime";
import { EmptyState } from "@/components/patterns/status/EmptyState";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { buttonVariants } from "@/components/ui/button";
import {
	Card,
	CardAction,
	CardContent,
	CardDescription,
	CardHeader,
	CardTitle,
} from "@/components/ui/card";
import { Skeleton } from "@/components/ui/skeleton";
import { hasText } from "@/lib/text";

interface RecentAuthActivityCardProps {
	overview?: ReactElement;
	unavailable?: boolean;
	state: PanelState<{ events: AuthActivity[] }>;
}

export function RecentAuthActivityCard({
	state,
	overview,
	unavailable = false,
}: RecentAuthActivityCardProps) {
	let body: ReactNode;
	if (state.status === "error") {
		body = (
			<QueryErrorAlert
				error={state.error}
				title="We could not load recent activity"
				pending={state.pending}
				onRetry={state.onRetry}
			/>
		);
	} else if (state.status === "loading") {
		body = (
			<div className="space-y-3">
				{["a", "b", "c", "d"].map((row) => (
					<Skeleton key={row} className="h-5 w-full" />
				))}
			</div>
		);
	} else if (unavailable) {
		body = <p className="text-sm text-muted-foreground">Could not check recent account activity</p>;
	} else if (state.events.length === 0) {
		body = <EmptyState variant="plain" icon={<ScrollText aria-hidden />} title="No activity yet" />;
	} else {
		body = (
			<ul className="space-y-2.5">
				{state.events.map((event) => {
					const severity = eventSeverity(event.eventType, event.result);
					const screenReaderPrefix = severityScreenReaderPrefix(severity);
					const actor =
						refLabel(event.actor, event.actingAccountId) ??
						refLabel(event.account, event.accountId);
					return (
						<li key={event.id} className="flex min-w-0 items-center gap-2 text-sm">
							<span
								className={`size-1.5 shrink-0 rounded-full ${severityDotClass(severity)}`}
								aria-hidden
							/>
							{hasText(screenReaderPrefix) && <span className="sr-only">{screenReaderPrefix}</span>}
							<span className="min-w-0 truncate">{eventLabel(event.eventType)}</span>
							{hasText(actor) ? (
								<span className="min-w-0 truncate text-muted-foreground">{actor}</span>
							) : null}
							<RelativeTime
								value={event.occurredAt}
								className="ms-auto shrink-0 text-xs whitespace-nowrap"
							/>
						</li>
					);
				})}
			</ul>
		);
	}

	return (
		<Card size="sm">
			<CardHeader>
				<CardTitle
					render={<h2>{overview == null ? "Recent activity" : "Server and accounts"}</h2>}
				/>
				{overview == null && <CardDescription>Sign-ins and account changes</CardDescription>}
				<CardAction>
					<Link
						to="/admin/settings/audit"
						search={{ tab: "signins" }}
						className={buttonVariants({ variant: "ghost", size: "sm" })}
					>
						View audit log
						<ArrowRight data-icon="inline-end" className="rtl:rotate-180" aria-hidden />
					</Link>
				</CardAction>
			</CardHeader>
			<CardContent className="@container">
				{overview == null ? (
					body
				) : (
					<div className="grid gap-6 @3xl:grid-cols-2">
						{overview}
						<div className="min-w-0 space-y-3">
							<h3 className="text-sm font-semibold">Sign-ins and account changes</h3>
							{body}
						</div>
					</div>
				)}
			</CardContent>
		</Card>
	);
}
