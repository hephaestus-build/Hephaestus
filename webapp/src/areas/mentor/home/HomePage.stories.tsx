import { useState } from "react";
import { expect, fn } from "storybook/test";
import preview from "#.storybook/preview";

import type { HomeFeedback, PracticePageFeedback } from "@/api/types.gen";
import { Button } from "@/components/ui/button";
import { InlineLink } from "@/components/ui/inline-link";
import { Skeleton } from "@/components/ui/skeleton";
import { withStandardPage } from "@/stories/decorators";

import { HomeFeedbackCard } from "./HomeFeedbackCard";
import { HomePage } from "./HomePage";

const HARBOUR = { slug: "harbour", name: "Harbour Course" };
const ROBOTICS = { slug: "robotics", name: "Robotics Club" };
const TIDE = { slug: "tide", name: "Open Tide" };
const preparedAt = new Date("2026-12-01T10:00:00Z");
const feedback = (
	id: string,
	headline: string,
	practice: string,
	workspace: HomeFeedback["workspace"],
	isNew: boolean,
): HomeFeedback => ({
	workspace,
	feedback: { id, headline, practice, practiceSlug: id, preparedAt, isNew, open: true },
});

const ITEMS = [
	feedback("test-plan", "Name what the test proves", "Test the behavior", HARBOUR, true),
	feedback(
		"error-recovery",
		"Say what happens when the import fails",
		"Handle errors",
		ROBOTICS,
		true,
	),
	feedback(
		"work-explanation",
		"Show why the change is needed",
		"Explain the change",
		HARBOUR,
		false,
	),
	feedback(
		"login-edge",
		"Test the request with an expired session",
		"Test the boundary",
		TIDE,
		false,
	),
	feedback("docs-link", "Give a link to the setup guide", "Write for the reader", TIDE, false),
];

const first = ITEMS[0];
if (first === undefined) {
	throw new Error("Home needs a feedback story.");
}
const firstCard: PracticePageFeedback = {
	kind: "FEEDBACK",
	id: first.feedback.id,
	headline: first.feedback.headline,
	practiceName: first.feedback.practice,
	practiceSlug: "test-the-behavior",
	body: "Two tests check that the form opens. Neither checks that you can save the values.",
	nextStep:
		"Add a test for saving a change, then reload the page and check that the new value is there.",
	groupName: null,
	groupSlug: null,
	whyItMatters: null,
	whatGoodLooksLike: null,
	evidence: [],
	preparedAt,
	readAt: preparedAt,
	cleanNeeded: 3,
	cleanWork: [],
	closedAt: null,
	closedBy: null,
	response: null,
	withdrawn: false,
	unverifiedHistory: false,
	copy: null,
};

const save = fn(async () => true);

function Cards({ rows, many }: { rows: HomeFeedback[]; many: boolean }) {
	const [open, setOpen] = useState(rows[0]?.feedback.id);
	return (
		<>
			<div className="space-y-2">
				{rows.map((row) => (
					<HomeFeedbackCard
						key={row.feedback.id}
						row={row}
						open={open === row.feedback.id}
						showWorkspace={many}
						onOpen={() => setOpen(open === row.feedback.id ? undefined : row.feedback.id)}
						state={{
							status: "ready",
							card: { ...firstCard, id: row.feedback.id, headline: row.feedback.headline },
						}}
						points={
							<ul aria-label="What the review found" className="divide-y rounded-md border">
								<li className="space-y-1 px-3 py-2">
									<InlineLink href="#review">#48 · Save settings</InlineLink>
									<p className="text-muted-foreground">
										The test never checks the saved values after reload.
									</p>
								</li>
								<li className="space-y-1 px-3 py-2">
									<InlineLink href="#review">#44 · Profile form</InlineLink>
									<p className="text-muted-foreground">The test checks that the form opens.</p>
								</li>
							</ul>
						}
						onAnswer={save}
						why={
							<Button variant="ghost" size="sm">
								Why?
							</Button>
						}
						discuss={
							<Button variant="ghost" size="sm">
								Discuss
							</Button>
						}
					/>
				))}
			</div>
			<InlineLink href="#feedback">All feedback</InlineLink>
		</>
	);
}

const goal = (
	<div className="space-y-1 text-sm">
		<p>Make my changes easier for a teammate to review.</p>
		<p className="text-muted-foreground">Used for answers in Harbour Course</p>
		<Button variant="outline" size="sm">
			Change goal
		</Button>
	</div>
);

const steps = (
	<div className="space-y-2">
		<div className="flex items-start justify-between gap-3 rounded-lg border p-3 text-sm">
			<div className="space-y-1">
				<p className="font-medium">Write the first test plan</p>
				<p className="text-muted-foreground">Friday · Testing small changes · Harbour Course</p>
				<p className="text-muted-foreground">Person to ask: Theo Marsh</p>
			</div>
			<Button variant="outline" size="sm">
				Done
			</Button>
		</div>
		<InlineLink href="#plans">All plans</InlineLink>
	</div>
);

const meta = preview.meta({
	component: HomePage,
	decorators: [withStandardPage],
	parameters: { layout: "fullscreen" },
	tags: ["page"],
	args: {
		feedback: <Cards rows={ITEMS} many />,
		steps,
		goal,
		nearest: (
			<>
				Friday · <InlineLink href="#step">Write the first test plan</InlineLink> · Harbour Course
			</>
		),
	},
});

export const ThreeWorkspaces = meta.story({
	play: async ({ canvas, userEvent }) => {
		await expect(canvas.getByRole("heading", { name: "Home" })).toBeVisible();
		await expect(canvas.getByRole("button", { name: "I fixed this" })).toBeVisible();
		await userEvent.click(canvas.getByRole("button", { name: /Say what happens/u }));
		await expect(canvas.getByRole("button", { name: /Say what happens/u })).toHaveAttribute(
			"aria-expanded",
			"true",
		);
		await userEvent.click(canvas.getByRole("button", { name: "I fixed this" }));
		await expect(save).toHaveBeenCalledWith("ADDRESSED");
	},
});

export const OneWorkspace = meta.story({
	args: {
		feedback: <Cards rows={ITEMS.filter(({ workspace }) => workspace === HARBOUR)} many={false} />,
	},
});

export const FirstDay = meta.story({
	args: {
		nearest: undefined,
		feedback: (
			<p className="text-sm text-muted-foreground">
				Nothing for you yet. Hephaestus writes here when a review of your work has something to say.
			</p>
		),
		firstSteps: (
			<section className="space-y-3">
				<h2 className="text-lg font-semibold">First steps</h2>
				<ul className="divide-y rounded-lg border text-sm">
					<li className="p-3">Choose where Hephaestus can use AI</li>
					<li className="p-3">Connect your GitHub account</li>
					<li className="p-3">Open a pull request for your first review</li>
					<li className="p-3">
						<InlineLink href="#example">See an example</InlineLink>
					</li>
				</ul>
			</section>
		),
		steps: (
			<p className="text-sm text-muted-foreground">
				Your next steps appear when a plan is published for you.
			</p>
		),
		goal: <Button variant="outline">Set your goal</Button>,
	},
});

export const NothingNew = meta.story({
	args: {
		quiet: true,
		feedback: (
			<p className="text-sm">
				Nothing new. Last review: <InlineLink href="#review">#48, 1 December</InlineLink>
			</p>
		),
	},
});

export const Teacher = meta.story({
	args: {
		nearest: undefined,
		feedback: (
			<p className="text-sm text-muted-foreground">
				Nothing for you yet. Hephaestus writes here when a review of your work has something to say.
			</p>
		),
		steps: (
			<p className="text-sm">
				You are the person to ask in 2 plans. <InlineLink href="#plans">All plans</InlineLink>
			</p>
		),
	},
});

export const WorkspaceUnavailable = meta.story({
	args: {
		feedback: (
			<>
				<div
					role="status"
					className="flex items-center justify-between gap-2 rounded-md border p-3 text-sm"
				>
					<span>We could not read Open Tide.</span>
					<Button variant="outline" size="sm">
						Try again
					</Button>
				</div>
				<Cards rows={ITEMS.filter(({ workspace }) => workspace !== TIDE)} many />
			</>
		),
	},
});

export const Loading = meta.story({
	args: {
		nearest: undefined,
		feedback: <Skeleton className="h-28 w-full" />,
		steps: <Skeleton className="h-16 w-full" />,
	},
});
