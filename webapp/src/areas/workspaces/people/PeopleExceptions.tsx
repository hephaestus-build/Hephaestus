import { type ReactElement, useId } from "react";

import { SectionLabel } from "@/components/patterns/page/SectionLabel";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { Button } from "@/components/ui/button";
import type { LoadState } from "@/lib/panel-state";
import { andList } from "@/lib/text";

import type { PeopleException } from "./people-address";
import { EXCEPTION_TEXT } from "./people-exceptions";

export interface ExceptionGroup {
	exception: PeopleException;
	/** The first people of the group, by name. */
	names: readonly string[];
	/** Whether the group has more people than it names. The list has no total, so it shows no number. */
	more: boolean;
}

interface Props {
	/** The groups that have somebody. With none, the strip is not there. */
	groups: readonly ExceptionGroup[];
	/** Set when a group could not be read: an absent strip would say that nothing is open. */
	failure?: Extract<LoadState, { status: "error" }>;
	/** The link that opens the list of one group. */
	listLink: (exception: PeopleException) => ReactElement;
}

/**
 * For a workspace admin, above the list of people: what is not set up between members and their
 * accounts, who it concerns, and the next step.
 */
export function PeopleExceptions({ groups, failure, listLink }: Props) {
	const headingId = useId();
	if (!failure && groups.length === 0) {
		return null;
	}
	return (
		<section aria-labelledby={headingId} className="space-y-2">
			<SectionLabel as="h2" id={headingId}>
				Accounts to connect
			</SectionLabel>
			{failure && <QueryErrorAlert title="Couldn’t load the accounts to connect" {...failure} />}
			{groups.length > 0 && (
				<ul className="flex flex-wrap gap-px overflow-hidden rounded-lg border bg-border">
					{groups.map(({ exception, names, more }) => {
						const { label, next, show } = EXCEPTION_TEXT[exception];
						return (
							<li
								key={exception}
								className="flex min-w-0 flex-1 basis-72 flex-col items-start gap-1 bg-background px-4 py-3 text-sm"
							>
								<h3 className="font-medium">{label}</h3>
								<p className="wrap-anywhere">{andList.format(more ? [...names, "more"] : names)}</p>
								<p className="mb-1 grow text-muted-foreground">{next}</p>
								<Button variant="outline" size="sm" render={listLink(exception)}>
									{show}
								</Button>
							</li>
						);
					})}
				</ul>
			)}
		</section>
	);
}
