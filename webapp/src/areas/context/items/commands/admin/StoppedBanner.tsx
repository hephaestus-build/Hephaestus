import { Link } from "@tanstack/react-router";
import { OctagonX } from "lucide-react";

import type { EmergencyStop } from "@/api/types.gen";
import { RelativeTime } from "@/components/patterns/content/RelativeTime";
import { Alert, AlertAction, AlertDescription, AlertTitle } from "@/components/ui/alert";
import { buttonVariants } from "@/components/ui/button";

export function StoppedBanner({ stoppedAt }: Pick<EmergencyStop, "stoppedAt">) {
	return (
		<Alert variant="destructive">
			<OctagonX aria-hidden />
			<AlertTitle className="min-w-0 break-words">
				Hephaestus is stopped: no reviews run and nothing is sent
			</AlertTitle>
			<AlertDescription className="min-w-0 break-words">
				New reviews wait, and conversations are paused in all workspaces.
				{stoppedAt ? (
					<>
						{" "}
						An instance admin stopped Hephaestus <RelativeTime value={stoppedAt} tooltip={false} />.
					</>
				) : null}
			</AlertDescription>
			<AlertAction>
				<Link
					to="/admin/settings"
					hash="silent-mode"
					className={buttonVariants({ variant: "outline", size: "sm" })}
				>
					Manage operating mode
				</Link>
			</AlertAction>
		</Alert>
	);
}
