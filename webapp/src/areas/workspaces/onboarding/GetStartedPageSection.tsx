import { focusOnArrival } from "@/lib/focus-on-arrival";

import { PageLayout } from "@/components/patterns/page/PageLayout";
import { Button } from "@/components/ui/button";

import { GetStartedList, type GetStartedState } from "./GetStarted";

export interface GetStartedPageSectionProps {
	/** Fragment target for the account menu link. */
	id?: string;
	state: GetStartedState;
	/** The reader hid the offer on their pages. */
	hidden: boolean;
	/** Shows the offer on the reader's pages again. */
	onShow: () => void;
	/** The address named this section (`#get-started`), as the account menu's link does. */
	asked?: boolean;
}

/**
 * Get started on the page that also holds the AI choice and the accounts: the first review, for an
 * admin the workspace's setup, and the ways to learn, in the page's own flow. The account menu's Get started leads here (`#get-started`).
 */
export function GetStartedPageSection({
	id = "get-started",
	state,
	hidden,
	onShow,
	asked = false,
}: GetStartedPageSectionProps) {
	return (
		<PageLayout width="focused" className="mt-8">
			<section id={id} aria-labelledby={`${id}-title`} className="flex flex-col gap-3">
				<h2
					ref={asked ? focusOnArrival : undefined}
					id={`${id}-title`}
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
