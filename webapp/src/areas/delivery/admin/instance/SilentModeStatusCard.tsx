import { Link } from "@tanstack/react-router";
import { ArrowRight, CircleHelp, Volume2, VolumeX } from "lucide-react";
import type { ReactNode } from "react";

import type { SilentMode } from "@/api/types.gen";
import { RelativeTime } from "@/components/patterns/content/RelativeTime";
import type { PanelState } from "@/lib/panel-state";

import { Badge } from "@/components/ui/badge";
import { Button, buttonVariants } from "@/components/ui/button";
import { Card, CardAction, CardContent, CardHeader, CardTitle } from "@/components/ui/card";
import { Skeleton } from "@/components/ui/skeleton";
import { problemIsRetryable } from "@/lib/problem-detail";

import { silentModeActor } from "./silent-mode-actor";

interface SilentModeStatusCardProps {
	state: PanelState<{ silentMode: SilentMode }>;
	/** The account that reads the page, so that the text can say "you". */
	readerId: string | undefined;
}

export function SilentModeStatusCard({ state, readerId }: SilentModeStatusCardProps) {
	const engaged = state.status === "ready" && state.silentMode.engaged;
	let Icon = CircleHelp;
	if (state.status === "ready") {
		Icon = engaged ? VolumeX : Volume2;
	}
	let body: ReactNode;
	if (state.status === "loading") {
		body = <Skeleton className="h-6 w-40" />;
	} else if (state.status === "error") {
		body = (
			<div className="space-y-1">
				<Badge variant="outline">Unknown</Badge>
				<p className="text-sm text-muted-foreground">
					We could not check whether silent mode is on.
				</p>
				{problemIsRetryable(state.error) && (
					<Button variant="outline" size="sm" pending={state.pending} onClick={state.onRetry}>
						Retry
					</Button>
				)}
			</div>
		);
	} else if (engaged) {
		const actor = silentModeActor(state.silentMode, readerId);
		body = (
			<div className="space-y-1">
				<Badge variant="destructive">Silent mode is on</Badge>
				<p className="text-sm text-muted-foreground">
					Workspace delivery is blocked
					{actor === undefined ? "" : `, turned on by ${actor}`}
					{state.silentMode.changedAt ? (
						<>
							{" "}
							<RelativeTime value={state.silentMode.changedAt} tooltip={false} />
						</>
					) : null}
					.
				</p>
			</div>
		);
	} else {
		body = (
			<div className="space-y-1">
				<Badge variant="secondary">Silent mode is off</Badge>
				<p className="text-sm text-muted-foreground">Each workspace’s delivery settings apply.</p>
			</div>
		);
	}

	return (
		<Card>
			<CardHeader>
				<CardTitle
					render={
						<h2 className="flex items-center gap-2">
							<Icon
								className={engaged ? "size-4 text-destructive" : "size-4 text-muted-foreground"}
								aria-hidden
							/>
							Delivery
						</h2>
					}
				/>

				<CardAction>
					<Link
						to="/admin/settings"
						hash="silent-mode"
						className={buttonVariants({ variant: "ghost", size: "sm" })}
					>
						Manage silent mode
						<ArrowRight data-icon="inline-end" className="rtl:rotate-180" aria-hidden />
					</Link>
				</CardAction>
			</CardHeader>
			<CardContent>{body}</CardContent>
		</Card>
	);
}
