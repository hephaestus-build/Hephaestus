import {
	ArgTypes,
	Canvas,
	Controls,
	Description,
	DocsContext,
	DocsPage,
	Source,
	Subtitle,
	Title,
	Unstyled,
} from "@storybook/addon-docs/blocks";
import { ArrowUpRightIcon } from "lucide-react";
import { lazy, Suspense, useContext, useRef, useState } from "react";

import { Button } from "@/components/ui/button";
import {
	Collapsible,
	CollapsibleContent,
	CollapsibleSummary,
	CollapsibleTrigger,
} from "@/components/ui/collapsible";
import { CopyButton } from "@/components/ui/copy-button";
import { Select, SelectContent, SelectTrigger, SelectValue } from "@/components/ui/select";
import { SelectEmpty, SelectInput, SelectList } from "@/components/ui/select-search";
import { ToastHost } from "@/components/ui/ToastHost";
import { reviewIds } from "@/stories/review-ids";
import { ReviewFrame } from "@/stories/ReviewFrame";

import { startCase, storyName } from "./component-name";
import { editableArgs, type ExampleArgs } from "./docs-controls";
import { groupExamples, type Example } from "./docs-examples";

declare const __COMPONENT_MODULES__: Readonly<Record<string, string>>;
const ComponentUsage = lazy(async () => import("./ComponentUsage"));

function JumpToExample({ items }: { items: { value: string; label: string }[] }) {
	const destination = useRef<HTMLElement | null>(null);
	return (
		<Select
			items={items}
			onOpenChange={(open) => {
				if (open) {
					destination.current = null;
				}
			}}
			onValueChange={(id) => {
				if (id !== null) {
					destination.current = document.getElementById(`anchor--${id}`);
					destination.current?.scrollIntoView({ block: "start" });
				}
			}}
		>
			<SelectTrigger aria-label="Jump to example" className="w-full max-w-xs">
				<SelectValue placeholder={`Jump to example (${items.length})`} />
			</SelectTrigger>
			<SelectContent aria-label="Examples" finalFocus={() => destination.current}>
				{items.length > 6 && (
					<>
						<SelectInput aria-label="Find an example" placeholder="Find an example…" />
						<SelectEmpty>No matching examples.</SelectEmpty>
					</>
				)}
				<SelectList aria-label="Examples" />
			</SelectContent>
		</Select>
	);
}

interface DocsStory extends Example, ExampleArgs {
	id: string;
	name: string;
	title: string;
	playFunction?: unknown;
}

function CanvasLink({ story: { id, name, playFunction } }: { story: DocsStory }) {
	const action = playFunction === undefined ? "Open in Canvas" : "Run in Canvas";
	return (
		<Button size="sm" variant="ghost" render={<a href={`?path=/story/${id}`} target="_top" />}>
			{action}
			<span className="sr-only"> {storyName(name)}</span>
			<ArrowUpRightIcon aria-hidden data-icon="inline-end" />
		</Button>
	);
}

export default function ComponentDocs() {
	const { componentStories } = useContext(DocsContext);
	const [comparison, setComparison] = useState<string>();
	const stories: DocsStory[] = componentStories();
	const first = stories[0];
	if (!first) {
		return <DocsPage />;
	}
	const title = first.title.split("/").at(-1) ?? first.title;
	const reviewId = /^(?:ui|patterns|design-system)\//u.test(first.title)
		? reviewIds[title]
		: undefined;
	const modulePath = __COMPONENT_MODULES__[first.title];
	const groups = groupExamples(stories);
	const items = groups
		.flatMap(({ story, interactions }) => [story, ...interactions])
		.map(({ id, name }) => ({ value: id, label: storyName(name) }));
	return (
		<>
			<Title>{startCase(title)}</Title>
			<Subtitle />
			<Description of="meta" />
			<Unstyled>
				<ToastHost />
				{modulePath !== undefined && (
					<div className="flex items-center gap-2 font-sans text-sm">
						<code className="min-w-0 wrap-anywhere select-all">{modulePath}</code>
						<CopyButton value={modulePath} aria-label="Copy import path" />
					</div>
				)}
				<Suspense fallback={null}>
					<ComponentUsage title={first.title} />
				</Suspense>
				<div className="my-4 flex flex-wrap items-start gap-3 font-sans text-sm text-foreground">
					{reviewId !== undefined && (
						<span className="flex items-center gap-1">
							<code className="text-xs text-muted-foreground select-all">{reviewId}</code>
							<CopyButton value={reviewId} aria-label={`Copy ${reviewId}`} />
						</span>
					)}
					{items.length > 1 && <JumpToExample items={items} />}
					<Collapsible className="min-w-0 data-open:w-full">
						<CollapsibleSummary>All props</CollapsibleSummary>
						<CollapsibleContent>
							<ArgTypes sort="requiredFirst" />
						</CollapsibleContent>
					</Collapsible>
				</div>
			</Unstyled>
			{groups.map(({ story, interactions }) => {
				const { id, name, moduleExport, parameters } = story;
				const isolated = parameters.docs?.story?.inline === false;
				const include = isolated ? [] : editableArgs(story);

				return (
					<Collapsible
						key={id}
						defaultOpen={!isolated && include.length > 0 && id === first.id}
						render={<section aria-labelledby={`anchor--${id}`} />}
					>
						<Unstyled>
							<div className="mt-8 mb-2 flex flex-wrap items-center gap-2 font-sans text-foreground">
								<h2
									id={`anchor--${id}`}
									tabIndex={-1}
									className="me-auto scroll-mt-5 text-lg font-semibold tracking-tight"
								>
									{storyName(name)}
								</h2>
								{comparison !== id && include.length > 0 && (
									<CollapsibleTrigger render={<Button size="sm" variant="outline" />}>
										Controls
									</CollapsibleTrigger>
								)}
								{reviewId !== undefined && (
									<Button
										size="sm"
										variant="outline"
										aria-pressed={comparison === id}
										onClick={() => setComparison(comparison === id ? undefined : id)}
									>
										Compare themes<span className="sr-only"> for {storyName(name)}</span>
									</Button>
								)}
								<CanvasLink story={story} />
							</div>
						</Unstyled>
						<Description of={moduleExport} />
						{comparison === id && reviewId !== undefined && (
							<Unstyled>
								<ReviewFrame id={reviewId} label={`${startCase(title)} · ${storyName(name)}`}>
									{(theme) => (
										// oxlint-disable-next-line react/iframe-missing-sandbox -- Each theme runs the same trusted preview with its own portal root.
										<iframe
											data-docs-example=""
											data-review-theme={theme}
											title={`${startCase(title)} – ${storyName(name)}, ${theme}`}
											className="h-80 w-full"
											src={`./iframe.html?viewMode=story&embed=true&id=${encodeURIComponent(id)}`}
										/>
									)}
								</ReviewFrame>
							</Unstyled>
						)}
						{comparison !== id && isolated && (
							<>
								{/* Embed mode skips the play. This frame runs the same trusted code as an inline example. */}
								{/* oxlint-disable-next-line react/iframe-missing-sandbox -- Vite modules require the preview origin. The frame separates focus, not trust. */}
								<iframe
									loading="lazy"
									data-docs-example=""
									title={`${startCase(title)} – ${storyName(name)}`}
									className="my-4 h-(--preview-height) max-h-[80svh] w-full rounded-lg border"
									style={{ "--preview-height": parameters.docs?.story?.height ?? "32rem" }}
									src={`./iframe.html?viewMode=story&embed=true&id=${encodeURIComponent(id)}`}
								/>
								<Collapsible>
									<CollapsibleSummary>Show code</CollapsibleSummary>
									<CollapsibleContent>
										<Source of={moduleExport} />
									</CollapsibleContent>
								</Collapsible>
							</>
						)}
						{comparison !== id && !isolated && (
							<>
								<Canvas of={moduleExport} story={{ autoplay: false }} />
								{include.length > 0 && (
									<CollapsibleContent>
										<Controls of={moduleExport} include={include} sort="requiredFirst" />
									</CollapsibleContent>
								)}
							</>
						)}
						{interactions.length > 0 && (
							<Unstyled>
								<div className="my-3 divide-y rounded-lg border px-4 font-sans text-foreground">
									{interactions.map((interaction) => (
										<div key={interaction.id} className="py-2">
											<div className="flex flex-wrap items-center justify-between gap-2">
												<h3
													id={`anchor--${interaction.id}`}
													tabIndex={-1}
													className="scroll-mt-5 text-sm font-medium"
												>
													{storyName(interaction.name)}
												</h3>
												<CanvasLink story={interaction} />
											</div>
											<Description of={interaction.moduleExport} />
										</div>
									))}
								</div>
							</Unstyled>
						)}
					</Collapsible>
				);
			})}
		</>
	);
}
