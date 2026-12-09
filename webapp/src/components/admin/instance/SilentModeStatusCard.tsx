import { Link } from "@tanstack/react-router";
import { ArrowRight, Volume2, VolumeX } from "lucide-react";
import type { ReactNode } from "react";

import type { InstanceSettings } from "@tumaet/hephaestus-sdk/generated/types.gen";
import { RelativeTime } from "@/components/common/RelativeTime";
import { Badge } from "@/components/ui/badge";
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

export interface SilentModeStatusCardProps {
	settings?: InstanceSettings;
	loading?: boolean;
	isError?: boolean;
}

export function SilentModeStatusCard({
	settings,
	loading = false,
	isError = false,
}: SilentModeStatusCardProps) {
	const engaged = settings?.silentModeEngaged === true;
	let body: ReactNode;
	if (loading) {
		body = <Skeleton className="h-6 w-40" />;
	} else if (isError) {
		body = (
			<div className="space-y-1">
				<Badge variant="outline">Unknown</Badge>
				<p className="text-sm text-muted-foreground">
					We could not read the delivery state. Open instance settings to check.
				</p>
			</div>
		);
	} else if (engaged) {
		body = (
			<div className="space-y-1">
				<Badge variant="destructive">Silent mode is on</Badge>
				<p className="text-sm text-muted-foreground">
					Workspace delivery is blocked
					{settings.silentModeChangedByAccountId == null
						? ""
						: `, turned on by account #${settings.silentModeChangedByAccountId}`}
					{settings.silentModeChangedAt ? (
						<>
							{" "}
							<RelativeTime value={settings.silentModeChangedAt} tooltip={false} />
						</>
					) : null}
					.
				</p>
			</div>
		);
	} else {
		body = (
			<div className="space-y-1">
				<Badge variant="success">Delivering</Badge>
				<p className="text-sm text-muted-foreground">
					Practice feedback and Slack messages go out normally.
				</p>
			</div>
		);
	}

	return (
		<Card>
			<CardHeader>
				<CardTitle className="flex items-center gap-2">
					{engaged ? (
						<VolumeX className="size-4 text-destructive" aria-hidden />
					) : (
						<Volume2 className="size-4 text-muted-foreground" aria-hidden />
					)}
					Delivery
				</CardTitle>
				<CardDescription>Outbound feedback and messages, instance-wide</CardDescription>
				<CardAction>
					<Link to="/admin/settings" className={buttonVariants({ variant: "ghost", size: "sm" })}>
						Manage
						<ArrowRight aria-hidden />
					</Link>
				</CardAction>
			</CardHeader>
			<CardContent>{body}</CardContent>
		</Card>
	);
}
