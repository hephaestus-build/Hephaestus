import { Link } from "@tanstack/react-router";
import { VolumeX } from "lucide-react";

import type { SilentMode } from "@/api/types.gen";
import { RelativeTime } from "@/components/patterns/content/RelativeTime";
import { Alert, AlertAction, AlertDescription, AlertTitle } from "@/components/ui/alert";
import { buttonVariants } from "@/components/ui/button";
import { asDate } from "@/lib/dates";
import { hasText } from "@/lib/text";

import { silentModeActor } from "./silent-mode-actor";

export interface SilentModeBannerProps {
	silentMode: SilentMode;
	/** The account that reads the page, so that the text can say "you". */
	readerId: string | undefined;
}

export function SilentModeBanner({ silentMode, readerId }: SilentModeBannerProps) {
	const actor = silentModeActor(silentMode, readerId);
	const engagedAt = asDate(silentMode.changedAt);

	return (
		<Alert variant="destructive">
			<VolumeX aria-hidden />
			<AlertTitle className="min-w-0 break-words">
				Silent mode is on: workspace delivery is blocked
			</AlertTitle>
			<AlertDescription className="min-w-0 break-words">
				Hephaestus withholds practice feedback, Slack messages, and email across all workspaces.
				{actor !== undefined || engagedAt ? (
					<>
						{" Turned on"}
						{actor === undefined ? "" : ` by ${actor}`}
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
