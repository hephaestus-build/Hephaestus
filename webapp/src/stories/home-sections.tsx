import { ArrowRight } from "lucide-react";
import { orbitPersonalLatestReview, story } from "#screenshot-story";
import { dateText } from "@/areas/mentor/plans/own-plan";
import { HomeStandings } from "@/areas/reviews/vocabulary/StandingSummaryBox";
import { GetStartedList } from "@/areas/workspaces/onboarding/GetStarted";
import { Section } from "@/components/patterns/page/Section";
import { Button } from "@/components/ui/button";
import { InlineLink } from "@/components/ui/inline-link";
import { itemName } from "@/lib/item-kinds";

const { orbit, nightwatch } = story.workspaces;

export function OrbitStandings({ many, allWell }: { many: boolean; allWell: boolean }) {
	return (
		<HomeStandings
			footer={
				orbitPersonalLatestReview?.completedAt != null && (
					<p className="w-full border-t pt-3 text-sm text-muted-foreground">
						Last review{" "}
						<InlineLink href="#review" tone="action">
							{itemName(orbitPersonalLatestReview.item)} {orbitPersonalLatestReview.item.title} ·{" "}
							{dateText(orbitPersonalLatestReview.completedAt)}
						</InlineLink>
					</p>
				)
			}
			label={orbit.name}
			rows={[
				...(many || allWell
					? [
							{
								name: "Exercise the failure path",
								slug: "exercise-the-failure-path",
								standing: "STRENGTH" as const,
							},
							{
								name: "Name the expected behavior",
								slug: "name-the-expected-behavior",
								standing: "STRENGTH" as const,
							},
						]
					: []),
				{ ...story.feedback.tests.practice, standing: allWell ? "STRENGTH" : "DEVELOPING" },
				{ ...story.feedback.verify.practice, standing: allWell ? "STRENGTH" : "MIXED" },
				{ ...story.waitingUpdate, standing: "STRENGTH" },
				{
					name: "Keep the change reviewable",
					slug: "keep-the-change-reviewable",
					standing: "STRENGTH",
				},
			]}
			link={(slug) => <a href={`#${slug}`} />}
			all={
				<InlineLink href="#practices" tone="action" size="sm">
					All practices <ArrowRight className="size-3.5" aria-hidden />
				</InlineLink>
			}
		/>
	);
}
export const nightwatchStandings = (
	<HomeStandings
		label={nightwatch.name}
		rows={[{ ...story.waitingUpdate, standing: "MIXED" }]}
		link={(slug) => <a href={`#night-${slug}`} />}
		all={
			<InlineLink href="#night" size="sm" tone="action">
				All practices <ArrowRight className="size-3.5" aria-hidden />
			</InlineLink>
		}
	/>
);
export const firstSteps = (
	<Section title="First steps">
		<div className="flex flex-wrap items-baseline gap-3 text-sm">
			<span>1 of 3 done</span>
			<InlineLink href="#connect" tone="action">
				Next · Connect your GitHub account
			</InlineLink>
		</div>
		<GetStartedList
			state={{
				status: "ready",
				setup: [
					{
						id: "ai",
						title: "Choose where Hephaestus can use AI",
						status: "done",
						summary: "You chose reviews on your work.",
					},
					{
						id: "connect",
						title: "Connect your GitHub account",
						status: "to-do",
						summary: "Hephaestus can then find the work you wrote.",
						action: <Button size="sm">Connect GitHub</Button>,
					},
					{
						id: "review",
						title: "Open a pull request",
						status: "cannot-start",
						summary: "Your first review will show which practices you met.",
					},
				],
				next: {
					rowId: "connect",
					about: "Connect your GitHub account",
					render: <a href="#connect" />,
				},
				learn: [
					{
						id: "example",
						title: "See an example",
						summary: "Read a review and the work behind it.",
						render: <a href="#example" />,
					},
				],
			}}
		/>
	</Section>
);
