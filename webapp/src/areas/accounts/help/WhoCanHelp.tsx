import { Link } from "@tanstack/react-router";

import { PlainTextWithLinks } from "@/components/patterns/content/PlainTextWithLinks";
import { DocLink } from "@/components/patterns/details/DocLink";
import { InlineLink } from "@/components/ui/inline-link";
import { Skeleton } from "@/components/ui/skeleton";

export interface WhoCanHelpProps {
	/** Whom to ask, in the words of who runs the server. */
	contact?: string;
	loading?: boolean;
	/** Runs when a link leaves this page, so that what holds the text can close. */
	onLeave: () => void;
}

/** Where a question gets an answer. It always ends in someone the reader can reach. */
export function WhoCanHelp({ contact, loading = false, onLeave }: WhoCanHelpProps) {
	const userGuide = <DocLink doc="userGuide">user guide</DocLink>;
	if (loading) {
		return (
			<div role="status" className="space-y-2">
				<span className="sr-only">Loading who can help</span>
				<Skeleton className="h-4 w-64 max-w-full" />
				<Skeleton className="h-4 w-40" />
			</div>
		);
	}
	if (contact === undefined) {
		return (
			<p>
				Look in the {userGuide}, or write to the address in the{" "}
				<InlineLink tone="prose" render={<Link to="/imprint" onClick={onLeave} />}>
					imprint
				</InlineLink>
				.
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
