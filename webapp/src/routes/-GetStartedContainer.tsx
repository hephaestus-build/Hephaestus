import { Link, useLocation } from "@tanstack/react-router";

import { useQuery } from "@tanstack/react-query";
import { getMemberOnboardingOptions } from "@/api/@tanstack/react-query.gen";
import { useGetStartedHidden } from "@/areas/workspaces/hooks/use-get-started-hidden";
import { useGetStartedState } from "@/areas/workspaces/hooks/use-get-started-state";
import { GetStartedCard } from "@/areas/workspaces/onboarding/GetStartedCard";
import { getStartedProgress } from "@/areas/workspaces/onboarding/GetStartedList";
import { GetStartedMenuItem } from "@/areas/workspaces/onboarding/GetStartedMenuItem";
import { GET_STARTED_ID } from "@/lib/get-started-id";

export interface GetStartedContainerProps {
	workspaceSlug: string;
	/** The card in the sidebar, or the entry in Help that stays when the reader puts the card away. */
	variant: "card" | "menu";
}

/** The reader's first steps while one is open. */
export default function GetStartedContainer({ workspaceSlug, variant }: GetStartedContainerProps) {
	return variant === "menu" ? (
		<MenuEntry workspaceSlug={workspaceSlug} />
	) : (
		<Card workspaceSlug={workspaceSlug} />
	);
}

function MenuEntry({ workspaceSlug }: { workspaceSlug: string }) {
	const { progress } = useOpenSteps(workspaceSlug);
	return progress && <GetStartedMenuItem workspaceSlug={workspaceSlug} {...progress} />;
}

/** A card that the reader put away reads none of the steps. */
function Card({ workspaceSlug }: { workspaceSlug: string }) {
	const onboarding = useQuery(getMemberOnboardingOptions({ path: { workspaceSlug } }));
	return onboarding.data?.getStartedHidden === false && <OpenCard workspaceSlug={workspaceSlug} />;
}

/** The steps, with their progress while one is open. */
function useOpenSteps(workspaceSlug: string) {
	const here = useLocation({ select: (location) => location.href });
	const state = useGetStartedState(workspaceSlug, here);
	const progress = getStartedProgress(state);
	return { state, progress: progress?.done === progress?.total ? undefined : progress };
}

function OpenCard({ workspaceSlug }: { workspaceSlug: string }) {
	const { state, progress } = useOpenSteps(workspaceSlug);
	const { hide } = useGetStartedHidden(workspaceSlug);
	if (progress === undefined) {
		return null;
	}
	return (
		<GetStartedCard
			{...progress}
			next={state.status === "ready" ? state.next?.about : undefined}
			pageLink={
				<Link to="/w/$workspaceSlug/onboarding" params={{ workspaceSlug }} hash={GET_STARTED_ID} />
			}
			onHide={hide}
		/>
	);
}
