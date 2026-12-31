import { UserRoundXIcon } from "lucide-react";
import type { ReactElement } from "react";

import { EmptyState } from "@/components/patterns/status/EmptyState";

/** The reader has no account in the tools of the page, so none of its work can be theirs. */
export function NoCodeAccount({ settingsLink }: { settingsLink?: ReactElement }) {
	return (
		<EmptyState
			headingLevel={2}
			icon={<UserRoundXIcon />}
			title={settingsLink ? "No connected account" : "No code activity to show"}
			description={
				settingsLink
					? "Connect an account you use for your work to see your activity."
					: "Activity here covers work, reviews and issues."
			}
			action={settingsLink}
		/>
	);
}
