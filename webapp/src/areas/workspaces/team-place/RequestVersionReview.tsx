import { PlayIcon } from "lucide-react";

import { useFocusOnLeave } from "@/components/common/use-focus-on-leave";
import { Alert, AlertDescription } from "@/components/ui/alert";
import { Button } from "@/components/ui/button";

export interface RequestVersionReviewProps {
	/** The version's name, such as "Journey map, version 2". */
	versionTitle: string;
	/** The request is in flight. */
	pending?: boolean;
	/** Why the server refused the last request, in its own words. */
	error?: string;
	onRequest: () => void;
	/** The heading that takes focus when the requested review takes this button off the page. */
	headingId: string;
}

/** Asks Hephaestus to review one submitted version for the whole team. A repeat returns the same review. */
export function RequestVersionReview({
	versionTitle,
	pending = false,
	error,
	onRequest,
	headingId,
}: RequestVersionReviewProps) {
	const keepFocusOnHeading = useFocusOnLeave(headingId);
	return (
		<div className="flex flex-col items-start gap-2 sm:items-end">
			<Button
				ref={keepFocusOnHeading}
				variant="outline"
				size="sm"
				pending={pending}
				aria-label={pending ? undefined : `Request review of ${versionTitle}`}
				data-agent-confirm="Starts a review of this version that the whole team reads."
				onClick={onRequest}
			>
				<PlayIcon aria-hidden data-icon="inline-start" />
				{pending ? "Requesting review…" : "Request review"}
			</Button>
			{error !== undefined && !pending && (
				<Alert variant="destructive" className="max-w-sm">
					<AlertDescription>{error}</AlertDescription>
				</Alert>
			)}
		</div>
	);
}
