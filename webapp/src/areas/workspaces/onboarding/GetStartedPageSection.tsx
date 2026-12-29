import { focusOnArrival } from "@/lib/focus-on-arrival";
import { GET_STARTED_ID } from "@/lib/get-started-id";

import { PageLayout } from "@/components/patterns/page/PageLayout";
import { Button } from "@/components/ui/button";

import { GetStartedList, type GetStartedState } from "./GetStartedList";

export interface GetStartedPageSectionProps {
	/** The fragment that leads here. A docs page with several sections gives each its own. */
	id?: string;
	state: GetStartedState;
	/** The reader hid the card in the sidebar. */
	hidden: boolean;
	/** Shows the card again. */
	onShow: () => void;
	/** The address named this section (`#get-started`), as the links in the sidebar and in Help do. */
	asked?: boolean;
}

/**
 * Get started on the page that also holds the AI choice and the accounts: the first review, for an
 * admin the workspace's setup, and the ways to learn, in the page's own flow.
 */
export function GetStartedPageSection({
	id = GET_STARTED_ID,
	state,
	hidden,
	onShow,
	asked = false,
}: GetStartedPageSectionProps) {
	const titleId = `${id}-title`;
	return (
		<PageLayout width="focused" className="mt-8">
			<section id={id} aria-labelledby={titleId} className="flex flex-col gap-3">
				<h2
					ref={asked ? focusOnArrival : undefined}
					id={titleId}
					tabIndex={-1}
					className="text-lg font-semibold focus-visible:outline-hidden"
				>
					Get started
				</h2>
				<GetStartedList state={state} />
				{hidden && (
					<div className="flex flex-wrap items-center gap-2 text-sm text-muted-foreground">
						<span>You hid Get started on your pages.</span>
						<Button variant="outline" size="sm" onClick={onShow}>
							Show it again
						</Button>
					</div>
				)}
			</section>
		</PageLayout>
	);
}
