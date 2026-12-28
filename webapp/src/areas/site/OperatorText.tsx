import type { LegalContentState } from "@/areas/site/lib/legal";
import { DocLink } from "@/components/patterns/details/DocLink";
import { Alert, AlertAction, AlertDescription, AlertTitle } from "@/components/ui/alert";
import { Skeleton } from "@/components/ui/skeleton";

/** Who reads the page. An instance admin can publish what is missing. */
export type SiteReader = "signed-out" | "member" | "instance-admin";

export interface OperatorTextProps {
	/** What the text is, in the middle of a sentence, such as "privacy notice". */
	name: string;
	reader: SiteReader;
	state: LegalContentState;
	/** Whom to ask while the operator published nothing. */
	askInstead?: string;
}

/** What stands for a text of the operator while it loads, after a failure or while there is none. */
export function OperatorText({ name, reader, state, askInstead }: OperatorTextProps) {
	if (state.status === "loading") {
		return (
			<div role="group" aria-label={`Loading the ${name}`} aria-busy="true" className="space-y-3">
				<Skeleton className="h-4" />
				<Skeleton className="h-4" />
				<Skeleton className="h-4 w-2/3" />
			</div>
		);
	}
	if (state.status === "error") {
		return (
			<Alert variant="destructive">
				<AlertDescription>We could not load the {name}. Reload to try again.</AlertDescription>
			</Alert>
		);
	}
	if (reader === "instance-admin") {
		return (
			<Alert>
				<AlertTitle>This server has no {name} yet</AlertTitle>
				<AlertDescription>
					Visitors read here that it is missing. The admin guide says what it must contain and where
					to put it.
				</AlertDescription>
				<AlertAction>
					<DocLink doc="legalPages">Publish the legal pages</DocLink>
				</AlertAction>
			</Alert>
		);
	}
	return (
		<p className="text-sm text-pretty text-muted-foreground">
			The operator of this server has not published its {name} yet. {askInstead}
		</p>
	);
}
