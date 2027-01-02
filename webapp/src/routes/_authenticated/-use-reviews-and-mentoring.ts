import { useOrganizationMentoring } from "@/areas/mentoring/conversations/admin/use-organization-mentoring";
import { useOrganizationReviews } from "@/areas/reviews/runs/use-organization-reviews";
import { combineReadFailures } from "@/lib/panel-state";
import { problemDetailOf, type StepUpChallenge, stepUpChallengeOf } from "@/lib/problem-detail";
import { toast } from "@/lib/toast";
import type { OrganizationReviewsAndMentoringProps } from "@/modules/organizations/organization/OrganizationReviewsAndMentoring";

/** The two switches of the organization, as the props of `OrganizationReviewsAndMentoring`. */
export function useReviewsAndMentoring(
	challenge: (required: StepUpChallenge) => void,
): OrganizationReviewsAndMentoringProps {
	const onError = (error: unknown) => {
		const required = stepUpChallengeOf(error);
		if (required) {
			challenge(required);
			return;
		}
		toast.error(problemDetailOf(error, "We could not save the switch. Try again."));
	};
	const { reviews, change: changeReviews } = useOrganizationReviews(onError);
	const { mentoring, change: changeMentoring } = useOrganizationMentoring(onError);

	let settings: OrganizationReviewsAndMentoringProps["settings"] = combineReadFailures([
		reviews,
		mentoring,
	]) ?? { status: "loading" };
	if (reviews.isSuccess && mentoring.isSuccess) {
		settings = {
			status: "ready",
			reviews: reviews.data.enabled,
			mentoring: mentoring.data.enabled,
		};
	}
	let saving: OrganizationReviewsAndMentoringProps["saving"];
	if (changeReviews.isPending) {
		saving = "reviews";
	} else if (changeMentoring.isPending) {
		saving = "mentoring";
	}
	return {
		settings,
		saving,
		onChange: (which, enabled) =>
			(which === "reviews" ? changeReviews : changeMentoring).mutate({ body: { enabled } }),
	};
}
