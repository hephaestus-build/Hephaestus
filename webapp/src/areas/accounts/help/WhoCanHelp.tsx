import { LegalLink } from "@/components/patterns/access/LegalLinks";
import { PlainTextWithLinks } from "@/components/patterns/content/PlainTextWithLinks";
import { DocLink } from "@/components/patterns/details/DocLink";
import { LoadingRegion } from "@/components/ui/loading-region";
import { Skeleton } from "@/components/ui/skeleton";

export interface WhoCanHelpProps {
	/** Whom to ask, in the words of who runs the server. */
	contact?: string;
	loading?: boolean;
}

/** Where a question gets an answer. It always ends in someone the reader can reach. */
export function WhoCanHelp({ contact, loading = false }: WhoCanHelpProps) {
	const userGuide = <DocLink doc="userGuide">user guide</DocLink>;
	if (loading) {
		return (
			<LoadingRegion label="Loading who can help">
				<div className="space-y-2">
					<Skeleton className="h-4 w-64 max-w-full" />
					<Skeleton className="h-4 w-40" />
				</div>
			</LoadingRegion>
		);
	}
	if (contact === undefined) {
		return (
			<p>
				Look in the {userGuide}, or write to the address in the{" "}
				<LegalLink to="/imprint">imprint</LegalLink>.
			</p>
		);
	}
	return (
		<div className="space-y-2">
			<p>Look in the {userGuide}, or ask here:</p>
			<PlainTextWithLinks text={contact} />
		</div>
	);
}
