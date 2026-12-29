import { cn } from "cn";
import { useState } from "react";
import { expect } from "storybook/test";
import preview from "#.storybook/preview";
import { InlineLink } from "@/components/ui/inline-link";
import { SegmentedControl, SegmentedControlItem } from "@/components/ui/segmented-control";
import { capitalise } from "@/lib/text";
import { samples, type Sample } from "@/stories/integrations/ladder-examples";
import { expectNoPageOverflow } from "@/stories/reflow";
import { ReviewFrame } from "@/stories/ReviewFrame";
import { ItemReference, refProps, type RefLevel } from "./ItemReference";
import { presentation } from "./presentation";
import surface from "@/integrations/NativeSurface.module.css";

const levels = [
	["mark", "Mark"],
	["number", "Number"],
	["short", "Short"],
	["named", "Named"],
] as const;
const expanded = [
	["placed", "Placed", "Give the source and place when records can be confused."],
	["rich", "Rich", "Add people, checks and time where they help a decision."],
	["preview", "Preview", "Open a reference to see its context without losing your place."],
	[
		"evidence",
		"Evidence",
		"These excerpts show the cited lines, messages or notes. Open the source for surrounding content.",
	],
] as const;
function Cell({ sample, level }: { sample: Sample; level: RefLevel }) {
	const props = refProps(sample.to, level, sample.facts);
	if (!props) {
		return <span className="text-xs text-muted-foreground">No number</span>;
	}
	return <ItemReference {...props} />;
}
function CompactRow({ sample }: { sample: Sample }) {
	return (
		<div className="grid w-full min-w-0 grid-cols-[auto_auto_1fr] items-start gap-x-5 gap-y-3 text-sm @[30rem]/review:grid-cols-[3rem_5rem_0.85fr_1.2fr]">
			{levels.map(([level, label]) => (
				<div
					key={level}
					className={cn(
						"grid min-w-0 gap-1",
						level === "named" && "col-span-full @[30rem]/review:col-span-1",
					)}
				>
					<span className="text-xs text-muted-foreground">{label}</span>
					<div className="min-w-0 wrap-anywhere">
						<Cell sample={sample} level={level} />
					</div>
				</div>
			))}
		</div>
	);
}

function Ladder({ initial = "all" }: { initial?: "all" | "preview" | "evidence" }) {
	const [view, setView] = useState<"all" | "preview" | "evidence">(initial);
	const [width, setWidth] = useState<"wide" | "phone">("wide");
	return (
		<main className="mx-auto grid max-w-[96rem] gap-7 px-4 py-6 sm:px-8 sm:py-9">
			<header className="grid gap-3">
				<nav className="flex items-center gap-2 text-sm">
					<InlineLink
						href="./?path=/story/integrations-overview--start-here"
						target="_top"
						tone="prose"
					>
						Providers
					</InlineLink>
					<span aria-hidden>/</span>Reference ladder
				</nav>
				<h1 className="text-2xl type-display sm:text-3xl">One reference, eight levels</h1>
				<p className="max-w-prose text-sm text-muted-foreground">
					A number fits a table. A reviewer needs the exact line. Compare the same five pieces of
					work in light and dark.
				</p>
			</header>
			<div className="flex flex-wrap items-center justify-between gap-3 border-b pb-3">
				<SegmentedControl
					aria-label="Show"
					value={view}
					onValueChange={(next) => setView(next ?? view)}
				>
					<SegmentedControlItem value="all">All levels</SegmentedControlItem>
					<SegmentedControlItem value="preview">Previews</SegmentedControlItem>
					<SegmentedControlItem value="evidence">Evidence</SegmentedControlItem>
				</SegmentedControl>
				<SegmentedControl
					aria-label="Width"
					value={width}
					onValueChange={(next) => setWidth(next ?? width)}
				>
					<SegmentedControlItem value="wide">Full width</SegmentedControlItem>
					<SegmentedControlItem value="phone">Phone</SegmentedControlItem>
				</SegmentedControl>
			</div>
			<div
				className={cn(
					"grid w-full min-w-0 gap-10 justify-self-center",
					width === "phone" && "max-w-[390px]",
				)}
			>
				{view === "all" && (
					<section className="grid min-w-0 gap-4">
						<h2 className="text-lg font-semibold">In a sentence or a cell</h2>
						{samples.map((sample) => {
							const { to, prefix } = sample;
							const Mark = presentation(to).mark;
							return (
								<div
									className={cn(
										"grid min-w-0 items-start gap-2",
										width === "wide" && "xl:grid-cols-[9rem_minmax(0,1fr)]",
									)}
									key={prefix}
								>
									<h3 className="flex items-center gap-2 text-sm font-medium">
										{Mark && <Mark size={20} aria-hidden />}
										{to.origin.name}
									</h3>
									<ReviewFrame id={`${prefix}-L1`} label={capitalise(to.noun.one)}>
										<CompactRow sample={sample} />
									</ReviewFrame>
								</div>
							);
						})}
					</section>
				)}
				{expanded.map(([level, title, help], i) =>
					view === "all" || view === level ? (
						<section key={level} className="grid min-w-0 gap-4">
							<header className="grid gap-1">
								<h2 className="text-lg font-semibold">{title}</h2>
								<p className="text-sm text-muted-foreground">{help}</p>
							</header>
							{samples.map((sample) => (
								<div
									key={sample.prefix}
									className={cn(
										"min-w-0",
										surface.wrapper,
										(level === "preview" || level === "evidence") && surface.paper,
									)}
									data-source={sample.prefix}
								>
									<ReviewFrame
										id={`${sample.prefix}-L${i + 2}`}
										label={`${sample.to.origin.name} · ${sample.to.noun.one}`}
									>
										<div className="w-full min-w-0 text-sm wrap-anywhere">
											<Cell sample={sample} level={level} />
										</div>
									</ReviewFrame>
								</div>
							))}
						</section>
					) : null,
				)}
			</div>
		</main>
	);
}
const meta = preview.meta({ parameters: { layout: "fullscreen" }, tags: ["!autodocs"] });
export const AllLevels = meta.story({
	render: () => <Ladder />,
	play: async ({ canvas }) => {
		await expect(canvas.getAllByRole("button", { name: /^Copy [A-Z]{2}-L[1-5]$/u })).toHaveLength(
			25,
		);
		await expectNoPageOverflow();
	},
});
export const Evidence = meta.story({ render: () => <Ladder initial="evidence" /> });
export const Previews = meta.story({ render: () => <Ladder initial="preview" /> });
export const Phone = meta.story({
	globals: { viewport: { value: "phone390" } },
	render: () => <Ladder />,
	play: async () => {
		await expectNoPageOverflow();
	},
});
