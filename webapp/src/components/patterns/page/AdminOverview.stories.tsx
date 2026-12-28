import { BrainCircuit } from "lucide-react";
import { expect, fn } from "storybook/test";
import preview from "#.storybook/preview";

import { InlineLink } from "@/components/ui/inline-link";

import {
	OverviewAttention,
	OverviewDecisions,
	OverviewSetup,
	OverviewStatus,
} from "./AdminOverview";
import { PageLayout } from "./PageLayout";

const attention = preview.meta({
	component: OverviewAttention,
	args: { faults: [], unchecked: [], checkedAt: "2026-10-20T09:30:00Z", onRetry: fn() },
});

export const AllClear = attention.story({
	play: async ({ canvas }) => {
		await expect(canvas.getByText("No admin action needed")).toBeVisible();
	},
});

export const IncompleteCheck = attention.story({
	args: {
		faults: [{ id: "slack-refused", title: "Slack refused access", detail: "Opened yesterday" }],
		unchecked: ["AI models"],
	},
	play: async ({ canvas, args, userEvent }) => {
		await expect(canvas.getByText("Slack refused access")).toBeVisible();
		await expect(canvas.queryByText("No admin action needed")).not.toBeInTheDocument();
		await userEvent.click(canvas.getByRole("button", { name: "Refresh overview" }));
		await expect(args.onRetry).toHaveBeenCalledOnce();
	},
});

export const WithSetup = attention.story({
	render: (args) => (
		<PageLayout>
			<OverviewSetup
				steps={[
					{
						id: "integrations",
						label: <InlineLink href="#integrations">Choose what Hephaestus reads</InlineLink>,
						done: true,
					},
					{
						id: "models",
						label: <InlineLink href="#models">Choose a model and budget</InlineLink>,
					},
				]}
			/>
			<OverviewAttention
				{...args}
				statusNote="Server silent mode stops feedback outside Hephaestus."
			/>
			<OverviewDecisions>
				<InlineLink href="#updates">Describe what changed and why</InlineLink>
			</OverviewDecisions>
			<OverviewStatus
				rows={[
					{
						id: "chat",
						label: <InlineLink href="#chat">Chat</InlineLink>,
						value: "A model is ready",
					},
				]}
			/>
		</PageLayout>
	),
});

export const LinkedStatus = attention.story({
	render: () => (
		<OverviewStatus
			title="Workspace settings"
			rows={[
				{
					id: "models",
					label: "AI models",
					value: "GPT-4o mini · $41 of $100 this month",
					icon: BrainCircuit,
					link: <a href="#models" />,
				},
			]}
		/>
	),
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("link", { name: /AI models.*GPT-4o mini/u })).toHaveAttribute(
			"href",
			"#models",
		);
	},
});

export const DecisionPending = attention.story({
	args: {
		decisions: [
			{
				id: "update",
				title: "Practice update · Describe what changed and why",
				action: <InlineLink href="#update">Review update</InlineLink>,
			},
		],
	},
	play: async ({ canvas }) => {
		await expect(canvas.queryByText("No admin action needed")).not.toBeInTheDocument();
		await expect(canvas.getByRole("link", { name: "Review update" })).toHaveAttribute(
			"href",
			"#update",
		);
	},
});
