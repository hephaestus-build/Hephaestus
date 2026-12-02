import { useEffect, useRef } from "react";

import { PageLayout } from "@/components/layout/PageLayout";
import { Button } from "@/components/ui/button";

import { GetStartedList, type GetStartedState } from "./GetStarted";

export interface GetStartedPageSectionProps {
	state: GetStartedState;
	/** The reader hid the offer on their pages. */
	hidden: boolean;
	/** Shows the offer on the reader's pages again; absent without an account. */
	onShow?: () => void;
	/** The address named this section (`#get-started`), as the account menu's link does. */
	asked?: boolean;
}

/**
 * Get started on the page that also holds the AI choice and the accounts: the first review and the
 * ways to learn, in the page's own flow. The account menu's Get started leads here (`#get-started`).
 */
export function GetStartedPageSection({
	state,
	hidden,
	onShow,
	asked = false,
}: GetStartedPageSectionProps) {
	const heading = useRef<HTMLHeadingElement>(null);
	// The section renders after the page's own read, so the browser's jump to the fragment has
	// already passed when it arrives: it brings itself into view and takes focus, as a jump would.
	useEffect(() => {
		if (asked) {
			heading.current?.focus();
		}
	}, [asked]);
	return (
		<PageLayout className="max-w-4xl px-6 pb-10">
			<section id="get-started" aria-labelledby="get-started-title" className="flex flex-col gap-3">
				<h2
					ref={heading}
					id="get-started-title"
					tabIndex={-1}
					className="text-lg font-semibold focus-visible:outline-hidden"
				>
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
