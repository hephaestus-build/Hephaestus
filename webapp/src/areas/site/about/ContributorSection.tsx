import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import type { LoadState } from "@/lib/panel-state";

import type { Contributor } from "@/api/types.gen";
import { ContributorGrid } from "@/components/patterns/content/ContributorGrid";

export interface ContributorSectionProps {
	/** Keep previously loaded credits visible during a failed refresh. */
	people: Contributor[];
	state: LoadState;
}

export function ContributorSection({ people, state }: ContributorSectionProps) {
	return (
		<div className="space-y-4">
			<p className="text-muted-foreground">
				<strong className="text-foreground">Contributors</strong> — students, researchers and
				open-source contributors have built Hephaestus.
			</p>
			<ContributorGrid contributors={people} loading={state.status === "loading"} />
			{state.status === "error" && (
				<QueryErrorAlert title="We could not load the contributor list" {...state} />
			)}
		</div>
	);
}
