import type { ReactElement } from "react";

import { HIT_AREA_24 } from "@/components/common/focus";
import { InlineLink } from "@/components/common/InlineLink";
import { Alert, AlertDescription } from "@/components/ui/alert";

import { EVIDENCE_GONE, type TeamThreadData, threadTitle } from "./team-threads";

export interface TeamThreadHeaderProps {
	thread: TeamThreadData;
	teamName: string;
	/** Opens the reviewed version, read-only. Only for a review whose version is available. */
	reviewedVersionLink?: ReactElement;
	/** Hephaestus does not mentor this team now. The cause stays on the record and is never shown. */
	mentorPaused?: boolean;
}

/**
 * The top of a review's discussion: which version it reviews, who reads it, and what has changed since it began. A
 * review whose version is gone says only that its evidence is no longer available, never why, and the messages that cited
 * it stay hidden.
 */
export function TeamThreadHeader({
	thread,
	teamName,
	reviewedVersionLink,
	mentorPaused = false,
}: TeamThreadHeaderProps) {
	const available = thread.contentState === "SHOWN";
	return (
		<header className="flex flex-col gap-2">
			<h2 className="text-lg font-semibold" dir="auto">
				{threadTitle(thread)}
			</h2>
			{available && reviewedVersionLink !== undefined && (
				<p className="text-sm text-muted-foreground">
					<InlineLink render={reviewedVersionLink} className={HIT_AREA_24}>
						Open the reviewed version
					</InlineLink>
				</p>
			)}
			<p className="text-sm text-muted-foreground">
				The current members of Team <bdi>{teamName}</bdi> read this review discussion. You see the
				messages from the time you joined.
			</p>
			{!available && (
				<Alert>
					<AlertDescription>
						{EVIDENCE_GONE}. The reviewed version can no longer be opened, and messages that cited
						it are hidden.
					</AlertDescription>
				</Alert>
			)}
			{mentorPaused && (
				<Alert>
					<AlertDescription>
						Hephaestus is not mentoring this team now. Reviews show their observations.
					</AlertDescription>
				</Alert>
			)}
		</header>
	);
}
