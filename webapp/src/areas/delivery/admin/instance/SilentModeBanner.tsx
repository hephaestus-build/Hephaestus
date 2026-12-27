import { Link } from "@tanstack/react-router";
import { VolumeX } from "lucide-react";

import type { SilentMode } from "@/api/types.gen";
import { RelativeTime } from "@/components/patterns/content/RelativeTime";
import { Alert, AlertAction, AlertDescription, AlertTitle } from "@/components/ui/alert";
import { buttonVariants } from "@/components/ui/button";
import { asDate } from "@/lib/dates";
import { hasText } from "@/lib/text";

export interface SilentModeBannerProps {
	silentMode: SilentMode;
}

export function SilentModeBanner({ silentMode }: SilentModeBannerProps) {
	const engagedAt = asDate(silentMode.changedAt);

	return (
		<Alert variant="destructive">
			<VolumeX aria-hidden />
			<AlertTitle className="min-w-0 break-words">
				Silent mode is on: workspace delivery is blocked
			</AlertTitle>
			<AlertDescription className="min-w-0 break-words">
				Hephaestus withholds practice feedback, Slack messages, and email across all workspaces.
				{silentMode.changedByAccountId != null || engagedAt ? (
					<>
						{" Turned on"}
						{silentMode.changedByAccountId == null
							? ""
							: ` by account #${silentMode.changedByAccountId}`}
						{engagedAt ? (
							<>
								{" "}
								<RelativeTime value={silentMode.changedAt} tooltip={false} />
							</>
						) : null}
						.{hasText(silentMode.reason) ? ` Reason: “${silentMode.reason}”` : ""}
					</>
				) : null}
			</AlertDescription>
			<AlertAction>
				<Link
					to="/admin/settings"
					hash="silent-mode"
					className={buttonVariants({ variant: "outline", size: "sm" })}
				>
					Manage silent mode
				</Link>
			</AlertAction>
		</Alert>
	);
}
