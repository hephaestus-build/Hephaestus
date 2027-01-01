import type { ReactElement, ReactNode } from "react";

import { LevelFacts } from "@/components/patterns/details/drawer/LevelFacts";
import { PageHeader } from "@/components/patterns/page/PageHeader";
import { Skeleton } from "@/components/ui/skeleton";

import { type PersonIdentity, personFacts, personMark, personState } from "./person-header-parts";

export interface PersonPageHeaderProps extends PersonIdentity {
	/** `PageBack` for history, or `PageBackLink` for a fixed destination. */
	back?: ReactNode;
	/** The actions of the page, such as `LevelActions`. */
	actions?: ReactElement;
	/** The person is on the way. The header keeps its shape. */
	loading?: boolean;
}

/** A person as a page: the parts of `PersonLevelHeader` in the same order, with more room. */
export function PersonPageHeader({
	back,
	actions,
	loading = false,
	...person
}: PersonPageHeaderProps) {
	return (
		<PageHeader
			back={back}
			title={
				<span className="flex min-w-0 items-center gap-3">
					{personMark(person, loading)}
					{loading ? (
						<>
							<span className="sr-only">Loading person…</span>
							<Skeleton aria-hidden className="h-8 w-64 max-w-full" />
						</>
					) : (
						<span data-agent-hidden className="min-w-0">
							{person.name}
						</span>
					)}
				</span>
			}
			status={loading ? undefined : personState(person)}
			description={
				loading ? (
					<Skeleton aria-hidden className="h-5 w-full max-w-xs" />
				) : (
					<LevelFacts facts={personFacts(person)} personal />
				)
			}
			actions={actions}
		/>
	);
}
