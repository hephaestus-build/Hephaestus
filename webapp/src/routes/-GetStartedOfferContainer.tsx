import { useQuery } from "@tanstack/react-query";
import { Link, useLocation } from "@tanstack/react-router";

import { getMemberOnboardingOptions } from "@/api/@tanstack/react-query.gen";
import { useGetStartedHidden } from "@/areas/workspaces/hooks/use-get-started-hidden";
import { useGetStartedState } from "@/areas/workspaces/hooks/use-get-started-state";
import { useShowGetStarted } from "@/areas/workspaces/hooks/use-show-get-started";
import {
	GetStarted,
	getStartedDone,
	GetStartedEntry,
} from "@/areas/workspaces/onboarding/GetStarted";

import { Section } from "@/components/patterns/page/Section";
import { Button } from "@/components/ui/button";
import { InlineLink } from "@/components/ui/inline-link";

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
	return variant === "sidebar" ? (
		<GetStarted state={state} pageLink={pageLink} onHide={hide} />
	) : (
		<GetStartedEntry state={state} pageLink={pageLink} onHide={hide} />
	);
}

export function WorkspaceIntroduction({
	workspaceSlug,
	workspaceName,
	hasExample,
}: {
	workspaceSlug: string;
	workspaceName: string;
	hasExample: boolean;
}) {
	const onboarding = useQuery(getMemberOnboardingOptions({ path: { workspaceSlug } }));
	const { show, showing } = useShowGetStarted(workspaceSlug);
	const hidden = onboarding.data?.getStartedHidden === true;
	if (!hasExample && !hidden) {
		return null;
	}
	return (
		<Section title={workspaceName} level={3} size="sm">
			<div className="flex flex-wrap items-center gap-3">
				{hasExample && (
					<InlineLink render={<Link to="/w/$workspaceSlug/example" params={{ workspaceSlug }} />}>
						See an example
					</InlineLink>
				)}
				{hidden && (
					<Button variant="outline" size="sm" pending={showing} onClick={show}>
						Show Get started
					</Button>
				)}
			</div>
		</Section>
	);
}
