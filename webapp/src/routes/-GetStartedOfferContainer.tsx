import { Link, useLocation } from "@tanstack/react-router";

import { useGetStartedHidden } from "@/areas/workspaces/hooks/use-get-started-hidden";
import { useGetStartedState } from "@/areas/workspaces/hooks/use-get-started-state";
import {
	GetStarted,
	getStartedDone,
	GetStartedEntry,
} from "@/areas/workspaces/onboarding/GetStarted";

export interface GetStartedOfferContainerProps {
	workspaceSlug: string;
	/** A button in the sidebar's footer on a wide window, or a line in the page's flow on a narrow one. */
	variant: "sidebar" | "entry";
}

/**
 * The reader's Get started offer while a setup step is still open: a button in the sidebar's footer
 * and its popover on a wide window, a line that links to the Get started page on a narrow one. It reads only
 * what the list shows, never the feedback cards, because reading them delivers them.
 */
export default function GetStartedOfferContainer({
	workspaceSlug,
	variant,
}: GetStartedOfferContainerProps) {
	const here = useLocation({ select: (location) => location.href });
	const state = useGetStartedState(workspaceSlug, here);
	const { hide } = useGetStartedHidden(workspaceSlug);
	const shown = state.status === "ready" && !getStartedDone(state);

	if (!shown) {
		return null;
	}
	const pageLink = (
		<Link to="/w/$workspaceSlug/onboarding" params={{ workspaceSlug }} hash="get-started" />
	);
	const onHide = () => {
		// The button that held focus leaves with the offer, so focus goes to the page, where the skip
		// link leads too.
		document.getElementById("main-content")?.focus({ preventScroll: true });
		hide();
	};
	return variant === "sidebar" ? (
		<GetStarted state={state} pageLink={pageLink} onHide={onHide} />
	) : (
		<GetStartedEntry state={state} pageLink={pageLink} onHide={onHide} />
	);
}
