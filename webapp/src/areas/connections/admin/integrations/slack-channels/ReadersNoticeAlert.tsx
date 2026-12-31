import { UsersIcon } from "lucide-react";

import { Alert, AlertAction, AlertDescription, AlertTitle } from "@/components/ui/alert";
import { Button } from "@/components/ui/button";

export interface ReadersNoticeAlertProps {
	/** How many channels can get the notice now. */
	count: number;
	onPost: () => void;
}

/** Channels whose threads only their participants can read, because nothing told the channel yet. */
export function ReadersNoticeAlert({ count, onPost }: ReadersNoticeAlertProps) {
	return (
		<Alert>
			<UsersIcon />
			<AlertTitle>
				{count === 1
					? "1 channel needs a thread access notice"
					: `${count} channels need a thread access notice`}
			</AlertTitle>
			<AlertDescription>
				Until Slack confirms the post, only people who posted in a thread can read it in Hephaestus.
			</AlertDescription>
			<AlertAction>
				<Button size="sm" variant="outline" onClick={onPost}>
					Post notice…
				</Button>
			</AlertAction>
		</Alert>
	);
}
