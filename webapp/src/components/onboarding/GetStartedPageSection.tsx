import { PageLayout } from "@/components/layout/PageLayout";
import { Button } from "@/components/ui/button";

import { GetStartedList, type GetStartedState } from "./GetStarted";

export interface GetStartedPageSectionProps {
	state: GetStartedState;
	/** The reader hid the offer on their pages. */
	hidden: boolean;
	/** Shows the offer on the reader's pages again; absent without an account. */
	onShow?: () => void;
}

/**
 * Get started on the page that also holds the AI choice and the accounts: the first review and the
 * ways to learn, in the page's own flow. The account menu's Get started leads here (`#get-started`).
 */
export function GetStartedPageSection({ state, hidden, onShow }: GetStartedPageSectionProps) {
	return (
		<PageLayout className="max-w-4xl px-6 pb-10">
			<section id="get-started" aria-labelledby="get-started-title" className="flex flex-col gap-3">
				<h2 id="get-started-title" className="text-lg font-semibold">
					Get started
				</h2>
				<GetStartedList state={state} />
				{hidden && onShow !== undefined && (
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
