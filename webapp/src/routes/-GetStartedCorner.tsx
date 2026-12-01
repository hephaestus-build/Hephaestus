import { Link, useLocation } from "@tanstack/react-router";
import { useEffect } from "react";

import { writeGetStartedRecord } from "@/components/onboarding/get-started-record";
import { GetStarted, getStartedDone, GetStartedEntry } from "@/components/onboarding/GetStarted";
import { useGetStartedState } from "@/hooks/use-get-started-state";
import { toast } from "@/lib/toast";

export interface GetStartedCornerContainerProps {
	accountId: string;
	workspaceSlug: string;
	/** A button in the corner of a wide window, or a line in the page's flow on a narrow one. */
	variant: "corner" | "entry";
}

/** The room the corner button takes, which a focused control scrolls clear of (WCAG technique C43). */
const CORNER_ROOM = "5rem";

/**
 * The reader's Get started offer while a setup step is still open: the corner button and its
 * popover on a wide window, a line that links to the Get started page on a narrow one. It reads only
 * what the list shows, never the feedback cards, because reading them delivers them.
 */
export default function GetStartedCornerContainer({
	accountId,
	workspaceSlug,
	variant,
}: GetStartedCornerContainerProps) {
	const here = useLocation({ select: (location) => location.href });
	const state = useGetStartedState(workspaceSlug, here);
	const shown = state.status === "ready" && !getStartedDone(state);
	const corner = shown && variant === "corner";

	// A control that takes focus scrolls clear of the corner button instead of under it.
	useEffect(() => {
		if (!corner) {
			return;
		}
		const root = document.documentElement;
		root.style.scrollPaddingBottom = CORNER_ROOM;
		return () => {
			root.style.scrollPaddingBottom = "";
		};
	}, [corner]);

	if (!shown) {
		return null;
	}
	const pageLink = (
		<Link to="/w/$workspaceSlug/onboarding" params={{ workspaceSlug }} hash="get-started" />
	);
	const hide = () => {
		writeGetStartedRecord(accountId, workspaceSlug, "hidden");
		toast("Get started is hidden. Get started in your account menu shows it again.", {
			action: {
				label: "Undo",
				onClick: () => writeGetStartedRecord(accountId, workspaceSlug, undefined),
			},
		});
	};
	return variant === "corner" ? (
		<GetStarted state={state} pageLink={pageLink} onHide={hide} />
	) : (
		<GetStartedEntry state={state} pageLink={pageLink} onHide={hide} />
	);
}
