import { cn } from "cn";
import { useState } from "react";
import { expect } from "storybook/test";
import preview from "#.storybook/preview";
import { InlineLink } from "@/components/ui/inline-link";
import { SegmentedControl, SegmentedControlItem } from "@/components/ui/segmented-control";
import { Toggle } from "@/components/ui/toggle";
import type { Comparison, Register } from "@/domain/integrations/contract/define-integration";
import { tools, useBoards, boardUrl } from "@/stories/integrations/boards";
import { checkPairs } from "@/stories/integrations/contrast";
import { SamplePair } from "@/stories/integrations/ProviderBoard";
import { expectNoPageOverflow } from "@/stories/reflow";

const topics = [
	["waiting", "Waiting for review"],
	["done", "Done"],
	["comment", "Someone commented"],
	["checks", "Checks"],
	["people", "Who takes part"],
] as const satisfies readonly [Comparison, string][];

function Compare() {
	const collections = useBoards();
	const [topic, setTopic] = useState<Comparison>("comment");
	const [register, setRegister] = useState<Register>("native");
	const [width, setWidth] = useState<"full" | "phone">("full");
	return (
		<main className="mx-auto grid max-w-[94rem] grid-cols-1 gap-6 p-4 sm:p-8">
			<InlineLink
				target="_top"
				href="./?path=/story/domain-integrations-overview--start-here"
				tone="prose"
			>
				Providers
			</InlineLink>
			<h1 className="text-3xl type-display">Compare tools</h1>
			<div className="flex flex-wrap items-center gap-2 border-y py-3">
				<nav className="flex flex-wrap gap-1" aria-label="Compare by">
					{topics.map(([id, label]) => (
						<Toggle
							key={id}
							size="sm"
							variant="default"
							pressed={id === topic}
							onPressedChange={() => setTopic(id)}
						>
							{label}
						</Toggle>
					))}
				</nav>
				<SegmentedControl
					aria-label="Presentation"
					value={register}
					onValueChange={(next) => setRegister(next ?? register)}
				>
					<SegmentedControlItem value="native">Native</SegmentedControlItem>
					<SegmentedControlItem value="compact">Compact</SegmentedControlItem>
				</SegmentedControl>
				<SegmentedControl
					aria-label="Width"
					value={width}
					onValueChange={(next) => setWidth(next ?? width)}
				>
					<SegmentedControlItem value="full">Full width</SegmentedControlItem>
					<SegmentedControlItem value="phone">Phone</SegmentedControlItem>
				</SegmentedControl>
			</div>
			<div
				className={cn(
					"grid w-full min-w-0 grid-cols-1 gap-6 justify-self-center",
					width === "phone" && "max-w-[390px]",
				)}
			>
				{collections.map(({ name, prefix, board }) => {
					if (!board) {
						return (
							<section key={prefix}>
								<h2>{name}</h2>
								<p role="status">{board === null ? "Preview unavailable" : "Loading examples…"}</p>
							</section>
						);
					}
					const piece = board.pieces.find((entry) => entry.compare === topic);
					const Mark = board.adapter.mark;
					return (
						<section
							key={board.prefix}
							className={cn(
								"grid min-w-0 grid-cols-1 items-start gap-3",
								width === "full" && "xl:grid-cols-[8rem_minmax(0,1fr)]",
							)}
						>
							<h2 className="flex items-center gap-2 text-base font-semibold">
								<Mark size={20} aria-hidden />
								<InlineLink href={boardUrl(name)} target="_top" tone="inherit">
									{board.adapter.name}
								</InlineLink>
							</h2>
							{piece ? (
								<SamplePair piece={piece} register={register} />
							) : (
								<p className="text-sm text-muted-foreground">No equivalent on this board.</p>
							)}
						</section>
					);
				})}
			</div>
		</main>
	);
}
const meta = preview.meta({ parameters: { layout: "fullscreen" } });
export const AcrossTools = meta.story({
	render: () => <Compare />,
	play: async ({ canvas, canvasElement }) => {
		await checkPairs(canvasElement, tools.length);
		await expect(canvas.getAllByRole("heading", { level: 2 })).toHaveLength(tools.length);
		await expectNoPageOverflow();
	},
});
export const Phone = meta.story({
	globals: { viewport: { value: "phone390" } },
	render: () => <Compare />,
	play: async ({ canvasElement }) => {
		await checkPairs(canvasElement, tools.length);
		await expectNoPageOverflow();
	},
});
