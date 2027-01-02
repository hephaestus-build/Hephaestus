import { Link } from "@tanstack/react-router";
import { OctagonX } from "lucide-react";

import type { RestoreBarrier } from "@/api/types.gen";
import { RelativeTime } from "@/components/patterns/content/RelativeTime";
import { Alert, AlertAction, AlertDescription, AlertTitle } from "@/components/ui/alert";
import { buttonVariants } from "@/components/ui/button";

export function RestoreHoldBanner({ heldSince }: Pick<RestoreBarrier, "heldSince">) {
	return (
		<Alert variant="destructive">
			<OctagonX aria-hidden />
			<AlertTitle className="min-w-0 break-words">
				Recovery paused reviews, conversations and delivery
			</AlertTitle>
			<AlertDescription className="min-w-0 break-words">
				Check the restored work before you resume.
				{heldSince === undefined ? null : (
					<>
						{" "}
						The hold began <RelativeTime value={heldSince} tooltip={false} />.
					</>
				)}
			</AlertDescription>
			<AlertAction>
				<Link
					to="/admin/settings"
					hash="held-sends"
					className={buttonVariants({ variant: "outline", size: "sm" })}
				>
					Check recovery
				</Link>
			</AlertAction>
		</Alert>
	);
}
