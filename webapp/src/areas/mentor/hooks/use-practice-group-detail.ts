import { useQuery } from "@tanstack/react-query";

import { getPracticeGuidanceOptions } from "@/api/@tanstack/react-query.gen";
import type { PracticeGuidanceDto, PracticeStanding, ReviewedPractice } from "@/api/types.gen";
import { type PanelState, panelState } from "@/components/common/panel-state";

export interface PracticeGroupDetailRequest {
	workspaceSlug: string;
	/** The open group level. Undefined while the drawer is closed. */
	groupSlug?: string;
	/** The open practice level, if any. */
	practiceSlug?: string;
	/**
	 * The developer's practice standings: the ones in the open group are the group's practices, and
	 * the open practice is found among all of them.
	 */
	practiceStandings: PracticeStanding[];
	reviewedPractices: ReviewedPractice[];
}

export interface PracticeGroupDetail {
	/**
	 * The open group's practices, with the catalog's words on each and where the developer stands.
	 */
	practices: PracticeStanding[];
	/**
	 * The open practice, whether or not a group level is open under it. Absent for a practice with
	 * no standing, such as one that offers guidance without automated review.
	 */
	practice?: PracticeStanding;
	/** The open practice's name and words when it has no standing to carry them. */
	described?: ReviewedPractice;
	/** The open practice's guidance; loading while no practice is open. */
	guidance: PanelState<PracticeGuidanceDto>;
}

export function usePracticeGroupDetail({
	workspaceSlug,
	groupSlug,
	practiceSlug,
	practiceStandings,
	reviewedPractices,
}: PracticeGroupDetailRequest): PracticeGroupDetail {
	const practice =
		practiceSlug === undefined
			? undefined
			: practiceStandings.find((candidate) => candidate.slug === practiceSlug);
	// Its own request, so the words the standing carries show while the picture is on its way. It
	// keeps the app's staleTime: the server answers a refetch of an unchanged guidance with a 304.
	const guidanceQuery = useQuery({
		...getPracticeGuidanceOptions({
			path: { workspaceSlug, practiceSlug: practiceSlug ?? "" },
		}),
		enabled: practiceSlug !== undefined,
	});

	const practices = practiceStandings.filter((candidate) => candidate.groupSlug === groupSlug);
	return {
		practices,
		practice,
		described:
			practice === undefined && practiceSlug !== undefined
				? reviewedPractices.find((candidate) => candidate.slug === practiceSlug)
				: undefined,
		guidance: panelState(guidanceQuery, (data) => ({ status: "ready" as const, ...data })),
	};
}
