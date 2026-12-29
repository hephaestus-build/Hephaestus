import { createContext, use } from "react";
import type { ReviewListLinkProps } from "@/areas/reviews/admin/practice-reviews/ReviewListLink";
import { formatUtcShortDay } from "@/lib/dates";
import { useJourney } from "@/stories/navigation/journey";
import { type OverviewPeriod, selectedBuckets, selectionOfDays } from "./overview-period";

export const Period = createContext<OverviewPeriod | null>(null);
function records(period: OverviewPeriod, target: ReviewListLinkProps["destination"]) {
	const { overview } = period;
	const { from, to } = target.search;
	const buckets = selectedBuckets(overview, selectionOfDays(overview, { from, to }));
	if (target.list === "results") {
		const practice = overview.practices.find(
			(row) => row.practiceSlug === target.search.practiceSlug?.[0],
		);
		if (target.search.markedIncorrect === true) {
			return Array.from(
				{ length: practice?.resultsMarkedIncorrect ?? overview.resultsMarkedIncorrect ?? 0 },
				() => `${practice?.practiceName ?? "Result"} · Marked incorrect`,
			);
		}
		if (target.search.practiceSlug !== undefined && !practice?.results) {
			return [];
		}
		if (practice?.results) {
			const outcomes = target.search.outcome;
			return Object.entries(practice.results).flatMap(([label, count]) => {
				const words = label.replaceAll(/[A-Z]/gu, (letter) => ` ${letter.toLowerCase()}`);
				if (
					outcomes !== undefined &&
					!outcomes.some((outcome) => outcome.toLowerCase().replaceAll("_", " ") === words)
				) {
					return [];
				}
				return Array.from({ length: count ?? 0 }, () => `${practice.practiceName} · ${words}`);
			});
		}
	}
	if (target.list === "feedback" && target.search.location !== undefined) {
		const rows =
			target.search.state?.includes("WITHHELD") === true ? period.withheld : period.delivered;
		const { location } = target.search;
		return Array.from(
			{ length: rows?.find((row) => row.reason === location)?.count ?? 0 },
			() => `${location} · ${target.search.state?.join(", ") ?? "Feedback"}`,
		);
	}
	return buckets.flatMap((bucket) => {
		const { breakdown } = bucket;
		let counts = breakdown?.reviews;
		let filter: string[] | undefined;
		if (target.list === "reviews") {
			filter = target.search.status;
			if (target.search.itemKind !== undefined) {
				counts = breakdown?.workKinds;
				filter = [target.search.itemKind];
			}
		} else if (target.list === "results") {
			counts = breakdown?.results;
			filter = target.search.outcome;
		} else if (target.list === "feedback") {
			counts = breakdown?.feedback;
			filter = target.search.state;
		}
		return Object.entries(counts ?? {}).flatMap(([state, count]) =>
			filter !== undefined && !filter.includes(state)
				? []
				: Array.from(
						{ length: count },
						() =>
							`${formatUtcShortDay(bucket.start)} · ${state.toLowerCase().replaceAll("_", " ")}`,
					),
		);
	});
}

export function ReviewListLink({ workspaceSlug, destination, ...props }: ReviewListLinkProps) {
	const { go } = useJourney();
	const period = use(Period);
	return (
		<a
			{...props}
			href={`#${workspaceSlug}-${destination.list}`}
			onClick={(event) => {
				event.preventDefault();
				if (
					destination.list === "reviews" &&
					(destination.search.queueState === "WAITING" ||
						destination.search.status?.[0] === "QUEUED")
				) {
					go("Waiting");
					return;
				}
				if (
					destination.list === "reviews" &&
					(destination.search.queueState === "RUNNING" ||
						destination.search.status?.[0] === "RUNNING")
				) {
					go("Running");
					return;
				}
				if (period) {
					go(
						"Records",
						destination.list.charAt(0).toUpperCase() + destination.list.slice(1),
						records(period, destination),
					);
				}
			}}
		/>
	);
}
