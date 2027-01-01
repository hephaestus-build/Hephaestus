import type { ReactNode } from "react";
import { LoadingRegion } from "@/components/ui/loading-region";

import type {
	LegalContentState,
	LegalPageId,
} from "@/areas/operations/installation/site/lib/legal";
import { DocLink } from "@/components/patterns/details/DocLink";
import { Alert, AlertAction, AlertDescription, AlertTitle } from "@/components/ui/alert";
import { Button } from "@/components/ui/button";
import { Skeleton } from "@/components/ui/skeleton";

/** Who reads the page. An instance admin can publish what is missing. */
export type SiteReader = "signed-out" | "member" | "instance-admin";

/** What the text is, in the middle of a sentence. */
const NAMES = {
	privacy: "privacy notice",
	imprint: "imprint",
	accessibility: "accessibility statement",
} satisfies Record<LegalPageId, string>;

export interface OperatorTextProps {
	page: LegalPageId;
	reader: SiteReader;
	state: LegalContentState;
	/** How the reader reaches the operator without the text. */
	children?: ReactNode;
}

/** What stands for a text of the operator while it loads, after a failure or while there is none. */
export function OperatorText({ page, reader, state, children }: OperatorTextProps) {
	const name = NAMES[page];
	if (state.status === "loading") {
		return (
			<LoadingRegion role="group" label={`Loading the ${name}`}>
				<div className="space-y-3">
					<Skeleton className="h-4" />
					<Skeleton className="h-4" />
					<Skeleton className="h-4 w-2/3" />
				</div>
			</LoadingRegion>
		);
	}
	return (
		<div className="space-y-4 text-pretty">
			{state.status === "error" ? (
				<Alert variant="destructive">
					<AlertTitle>We could not load the {name}</AlertTitle>
					<AlertAction>
						<Button variant="outline" pending={state.pending} onClick={state.onRetry}>
							{state.pending ? "Retrying…" : "Retry"}
						</Button>
					</AlertAction>
				</Alert>
			) : (
				<p>The {name} is unavailable on this server.</p>
			)}
			{children}
			{reader === "instance-admin" && (
				<Alert role="note">
					<AlertDescription>
						{state.status === "error" ? "Check the public response for" : "Publish"}{" "}
						<code className="wrap-anywhere">/legal-overrides/{page}.md</code>. Only instance admins
						see this note.
					</AlertDescription>
					<AlertAction>
						<DocLink doc="legalPages">Publish the legal pages</DocLink>
					</AlertAction>
				</Alert>
			)}
		</div>
	);
}
