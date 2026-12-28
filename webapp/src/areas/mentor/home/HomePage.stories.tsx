import { ArrowRight } from "lucide-react";
import { useState } from "react";
import { expect, fn } from "storybook/test";
import preview from "#.storybook/preview";

import type { HomeFeedback } from "@/api/types.gen";
import { NoWorkspace } from "@/components/patterns/status/NoWorkspace";
import { PracticeFeedbackDisclosure } from "@/components/practice-vocabulary/PracticeFeedbackDisclosure";
import { Button } from "@/components/ui/button";
import { InlineLink } from "@/components/ui/inline-link";
import { Skeleton } from "@/components/ui/skeleton";
import { withStandardPage } from "@/stories/decorators";
import { NEW_FEEDBACK_CARD } from "@/stories/practice-feedback-cards-story-mock-data";
import { pullRequest } from "@/stories/practice-profile-story-mock-data";

import { GoalSummary, HomePage, UpcomingStep } from "./HomePage";

const ORBIT = { slug: "orbit", name: "Orbit Labs" };
const HARBOUR = { slug: "harbour", name: "Harbour Course" };
const NIGHT_WATCH = { slug: "nightwatch", name: "Night Watch" };
const preparedAt = new Date("2026-10-20T08:30:00Z");
const ITEMS: HomeFeedback[] = [
	{
		workspace: ORBIT,
		feedback: {
			id: "verification",
			headline: "Reviewers cannot see how to check your change",
			practice: "State how to verify the change",
			practiceSlug: "state-how-to-verify-the-change",
			preparedAt,
			isNew: true,
			open: true,
		},
	},
	{
		workspace: ORBIT,
		feedback: {
			id: "tests",
			headline: "New behavior arrives without a test",
			practice: "Include tests with the change",
			practiceSlug: "include-tests-with-the-change",
			preparedAt,
			isNew: false,
			open: true,
		},
	},
];

const save = fn();

const titles: Record<number, string> = {
	219: "Page the dashboard query",
	223: "Export queue depth as a metric",
	214: "Retry the ingest client with backoff",
	226: "Expire cached tenant lookups",
};

function Cards({ rows, many }: { rows: HomeFeedback[]; many: boolean }) {
	const [open, setOpen] = useState(rows[0]?.feedback.id);
	return (
		<>
			<div className="space-y-2">
				{rows.map((row) => (
					<PracticeFeedbackDisclosure
						key={row.feedback.id}
						disclosure={{
							id: row.feedback.id,
							headline: row.feedback.headline,
							practice: row.feedback.practice,
							workspace: many ? row.workspace.name : undefined,
							state: row.feedback.isNew ? "new" : "open",
							open: open === row.feedback.id,
							onOpenChange: (expanded) => setOpen(expanded ? row.feedback.id : undefined),
							detail: {
								status: "ready",
								card: {
									...NEW_FEEDBACK_CARD,
									feedbackId: row.feedback.id,
									practiceName: row.feedback.practice,
									practiceSlug: row.feedback.practiceSlug,
									headline: row.feedback.headline,
									preparedAt,
									timestamp: preparedAt,
									state: "open",
									reviewedWork: (row.feedback.id === "verification" ? [219, 223] : [214, 226]).map(
										(number) => ({
											ref: { ...pullRequest(number), title: titles[number] },
											date: preparedAt,
											outcome: "NOT_MET",
										}),
									),
								},
							},
						}}
						point={{
							kind: "IMPROVE",
							seen: row.feedback.headline,
							why:
								row.feedback.id === "verification"
									? "The dashboard change gives reviewers no steps to check the second page."
									: "The ingest retry and the cache expiry each add behavior that has no test.",
							next:
								row.feedback.id === "verification"
									? "Describe how to open the second page and what its result should contain."
									: "Add a test for the last retry and a test for an expired cache entry.",
							example: null,
							practiceNames: [row.feedback.practice],
							places: [],
						}}
						onResolve={save}
						onDisagree={fn()}
						onRate={fn()}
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
			<InlineLink href="#feedback" tone="action">
				All feedback <ArrowRight className="size-3.5" aria-hidden />
			</InlineLink>
		</>
	);
}

const goal = (
	<GoalSummary
		words="Explain my changes so that a reviewer can check them alone."
		workspaceName={ORBIT.name}
		onEdit={fn()}
	/>
);

const steps = (
	<div className="space-y-2">
		<div className="flex items-start justify-between gap-3 rounded-lg border p-3 text-sm">
			<div className="space-y-1">
				<p className="font-medium">Write the first test plan</p>
				<p className="text-muted-foreground">Friday · First release · {HARBOUR.name}</p>
				<p className="text-muted-foreground">Person to ask: Theo Marsh</p>
			</div>
			<Button variant="outline" size="sm">
				Done
			</Button>
		</div>
		<InlineLink href="#plans" tone="action">
			All plans <ArrowRight className="size-3.5" aria-hidden />
		</InlineLink>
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
			<UpcomingStep>
				<InlineLink href="#step" tone="action">
					Friday · Write the first test plan · {HARBOUR.name}{" "}
					<ArrowRight className="size-3.5" aria-hidden />
				</InlineLink>
			</UpcomingStep>
		),
	},
});

export const ThreeWorkspaces = meta.story({
	play: async ({ canvas, userEvent }) => {
		await expect(canvas.getByRole("heading", { name: "Home" })).toBeVisible();
		await expect(canvas.getByText("Next step", { exact: true })).toBeVisible();
		await expect(canvas.getByText("New", { exact: true })).toBeVisible();
		await expect(
			canvas.getAllByText("State how to verify the change", { exact: true }),
		).toHaveLength(1);
		await expect(canvas.getByRole("button", { name: "I fixed this" })).toBeVisible();
		await userEvent.click(canvas.getByRole("button", { name: /^New behavior arrives/u }));
		await expect(canvas.getByRole("button", { name: /^New behavior arrives/u })).toHaveAttribute(
			"aria-expanded",
			"true",
		);
		await userEvent.click(canvas.getByRole("button", { name: "I fixed this" }));
		await expect(save).toHaveBeenCalledWith("ADDRESSED");
	},
});

export const OneWorkspace = meta.story({
	args: {
		feedback: <Cards rows={ITEMS} many={false} />,
		nearest: undefined,
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("button", { name: "About feedback cards" })).toBeVisible();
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
		goal: <GoalSummary onEdit={fn()} />,
	},
});

export const NothingNew = meta.story({
	args: {
		goalFirst: true,
		nearest: undefined,
		feedback: (
			<p className="text-sm">
				Nothing new. Last review: <InlineLink href="#review">#223, 20 October</InlineLink>
			</p>
		),
	},
	play: async ({ canvas }) => {
		await expect(canvas.getAllByRole("heading", { level: 2 })[0]).toHaveTextContent("Your goal");
		await expect(canvas.getByText("Used in private answers in Orbit Labs.")).toBeVisible();
	},
});

export const Teacher = meta.story({
	args: {
		nearest: undefined,
		goal: <GoalSummary onEdit={fn()} />,
		feedback: (
			<p className="text-sm text-muted-foreground">
				Nothing for you yet. Hephaestus writes here when a review of your work has something to say.
			</p>
		),
		steps: (
			<div className="space-y-2 text-sm">
				<div className="rounded-lg border p-3">
					<InlineLink href="#release" tone="action">
						First release · 7 people · You are the person to ask{" "}
						<ArrowRight className="size-3.5" aria-hidden />
					</InlineLink>
				</div>
				<InlineLink href="#plans" tone="action">
					All plans <ArrowRight className="size-3.5" aria-hidden />
				</InlineLink>
			</div>
		),
	},
});

export const WithoutWorkspace = meta.story({
	args: {
		feedback: undefined,
		steps: undefined,
		goal: <GoalSummary onEdit={fn()} />,
		nearest: undefined,
		empty: (
			<NoWorkspace
				headingLevel={2}
				creation="allowed"
				secondaryAction={
					<InlineLink href="#administration" tone="prose">
						Instance administration
					</InlineLink>
				}
			/>
		),
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("heading", { name: "No workspace" })).toBeVisible();
		await expect(canvas.getByRole("link", { name: "Create workspace" })).toBeVisible();
		await expect(canvas.getByRole("button", { name: "Set a goal" })).toBeVisible();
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
					<span>We could not read {NIGHT_WATCH.name}.</span>
					<Button variant="outline" size="sm">
						Try again
					</Button>
				</div>
				<Cards rows={ITEMS} many />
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
