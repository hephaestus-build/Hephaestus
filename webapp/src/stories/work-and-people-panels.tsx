import { fn } from "storybook/test";
import type { TeamInfo } from "@/api/types.gen";
import { ActivityWeeklySummary } from "@/areas/work/activity/ActivityWeeklySummary";
import { TeamReviews, teamReviews } from "@/areas/work/activity/ReviewCoverage";
import { TeamRoster } from "@/areas/work/activity/TeamRoster";
import { ReviewAttempts, WorkReviewList } from "@/areas/work/activity/WorkReviewList";
import { AwaitingReview } from "@/areas/workspaces/people/MemberWork";
import { Section } from "@/components/patterns/page/Section";
import { readyOverview, OVERVIEW } from "./activity-story-data";
import { documentAttempts, reviewedWork } from "./reviewed-work";
import { reviewActivity, rosterActivity, rosterWork } from "./team-roster-fixtures";
import { orbitTeams } from "./work-and-people-story-data";

const reviewLink = (id: string) => <a href={`#review-${id}`} />;
export const waitingForReview = <AwaitingReview workspaceSlug="orbit" work={rosterWork} />;

export const personReviews = (
	<WorkReviewList
		staff
		state={{ status: "ready", reviews: reviewedWork }}
		history={() => (
			<ReviewAttempts
				state={{ status: "ready", reviews: documentAttempts }}
				reviewLink={(row) => <a href={`#review-${row.reviewId}`} />}
			/>
		)}
		reviewLink={(row) => <a href={`#review-${row.reviewId}`} />}
		feedbackLink={(_, id) => <a href={`#feedback-${id}`} />}
	/>
);
export const weeklyActivity = (
	<ActivityWeeklySummary
		providerType="GITHUB"
		state={readyOverview(OVERVIEW)}
		week={{ onChange: fn() }}
	/>
);
export const teamActivity = (team: TeamInfo) => (
	<>
		<Section title="Project activity by week">{weeklyActivity}</Section>
		<Section title="Hephaestus reviews of members’ work">
			<TeamReviews
				reviewLink={reviewLink}
				reviews={teamReviews(team.members, rosterWork, reviewActivity)}
			/>
		</Section>
	</>
);
export const directoryTeamWork = (
	<TeamRoster
		reviewLink={reviewLink}
		workspaceSlug="orbit"
		teams={orbitTeams}
		activity={{ status: "ready", people: rosterActivity }}
		open={{ status: "ready", work: rosterWork }}
		coverage={{ status: "ready", members: reviewActivity }}
		period={{ kind: "preset", preset: "90d" }}
		updating={false}
		search=""
		onSearch={fn()}
		onPeriodChange={fn()}
	/>
);
