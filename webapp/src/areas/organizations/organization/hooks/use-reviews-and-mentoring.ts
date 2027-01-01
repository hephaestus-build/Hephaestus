import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import {
	adminGetMentoringOptions,
	adminGetReviewsOptions,
	adminUpdateMentoringMutation,
	adminUpdateReviewsMutation,
} from "@/api/@tanstack/react-query.gen";
import type { OrganizationReviewsAndMentoringProps } from "@/areas/organizations/organization/admin/OrganizationReviewsAndMentoring";
import { combineReadFailures } from "@/lib/panel-state";
import { problemDetailOf, type StepUpChallenge, stepUpChallengeOf } from "@/lib/problem-detail";
import { toast } from "@/lib/toast";
import { useQueryReadRefusal } from "@/runtime/tanstack-query/use-query-read-refusal";

/** The two switches of the organization, as the props of `OrganizationReviewsAndMentoring`. */
export function useReviewsAndMentoring(
	challenge: (required: StepUpChallenge) => void,
): OrganizationReviewsAndMentoringProps {
	const client = useQueryClient();
	const reviewsOptions = adminGetReviewsOptions();
	const reviews = useQuery(reviewsOptions);
	useQueryReadRefusal(reviewsOptions.queryKey, reviews.isError, reviews.error);
	const mentoringOptions = adminGetMentoringOptions();
	const mentoring = useQuery(mentoringOptions);
	useQueryReadRefusal(mentoringOptions.queryKey, mentoring.isError, mentoring.error);

	const onError = (error: unknown) => {
		const required = stepUpChallengeOf(error);
		if (required) {
			challenge(required);
			return;
		}
		toast.error(problemDetailOf(error, "We could not save the switch. Try again."));
	};
	// A lost response can follow a saved change, so each switch is read again.
	const changeReviews = useMutation({
		...adminUpdateReviewsMutation(),
		onSuccess: (saved) => {
			client.setQueryData(reviewsOptions.queryKey, saved);
		},
		onError,
		onSettled: async () => client.invalidateQueries({ queryKey: reviewsOptions.queryKey }),
	});
	const changeMentoring = useMutation({
		...adminUpdateMentoringMutation(),
		onSuccess: (saved) => {
			client.setQueryData(mentoringOptions.queryKey, saved);
		},
		onError,
		onSettled: async () => client.invalidateQueries({ queryKey: mentoringOptions.queryKey }),
	});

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
