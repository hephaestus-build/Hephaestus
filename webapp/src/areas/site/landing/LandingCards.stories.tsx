import preview from "#.storybook/preview";

import {
	LandingBubble,
	LandingCard,
	LandingGoal,
	LandingGoingWell,
	LandingMessage,
	LandingNextStep,
	LandingNote,
	LandingNoteText,
	LandingPractice,
	LandingReview,
	LandingWorkItem,
} from "./LandingCards";

const meta = preview.meta({
	component: LandingCard,
	tags: ["autodocs"],
	args: { children: null },
	decorators: [
		(Story) => (
			<div className="max-w-xs p-6">
				<Story />
			</div>
		),
	],
});

export const IssueWithAStrength = meta.story({
	render: () => (
		<>
			<LandingCard tilt={-2.5}>
				<LandingWorkItem kind="issue" number={412} title="Two tickets for the last seat" />
			</LandingCard>
			<LandingNote tilt={2}>
				<LandingPractice name="State a problem a maintainer can act on" color="violet" />
				<LandingNoteText>
					<LandingGoingWell />
					<p className="mt-1.5">Now a teammate can try it, too.</p>
				</LandingNoteText>
			</LandingNote>
		</>
	),
});

export const PullRequestWithANextStep = meta.story({
	render: () => (
		<>
			<LandingCard tilt={2.5}>
				<LandingWorkItem kind="pull request" number={418} title="Prevent double bookings" />
			</LandingCard>
			<LandingNote tilt={-2} side="right">
				<LandingNextStep>Check that only one booking succeeds.</LandingNextStep>
			</LandingNote>
		</>
	),
});

export const ClosedIssue = meta.story({
	render: () => (
		<LandingCard>
			<LandingWorkItem kind="issue" number={412} title="Two tickets for the last seat" closed />
		</LandingCard>
	),
});

export const Review = meta.story({
	render: () => (
		<LandingCard>
			<LandingReview number={431}>Could we highlight pairs?</LandingReview>
		</LandingCard>
	),
});

export const Goal = meta.story({
	render: () => (
		<LandingCard>
			<LandingGoal />
		</LandingCard>
	),
});

export const Conversation = meta.story({
	render: () => (
		<LandingNote>
			<LandingNoteText>
				<LandingMessage from="hephaestus">
					<p>I’d open with your story.</p>
				</LandingMessage>
			</LandingNoteText>
		</LandingNote>
	),
});

export const Bubble = meta.story({
	render: () => (
		<LandingBubble tail="down" speaker="Hephaestus says:">
			<p className="text-lg font-bold">Want to try it on me first?</p>
		</LandingBubble>
	),
});

export const DarkMode = IssueWithAStrength.extend({ globals: { theme: "dark" } });
