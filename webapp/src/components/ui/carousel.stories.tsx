import type { ComponentProps } from "react";
import { expect, fn, waitFor } from "storybook/test";
import preview from "#.storybook/preview";

import { Card, CardContent, CardDescription, CardHeader, CardTitle } from "@/components/ui/card";
import {
	Carousel,
	CarouselContent,
	CarouselIndicator,
	CarouselIndicatorGroup,
	CarouselItem,
	CarouselNext,
	CarouselPrevious,
	CarouselViewport,
} from "@/components/ui/carousel";
import { expectFocusRing, expectSolidFocusLine } from "@/stories/focus";
import { expectNoPageOverflow } from "@/stories/reflow";
import { expectTouchTarget } from "@/test/controls";

const examples = [
	{
		title: "Explain why",
		summary: "Say what the change makes possible, then what it does.",
		detail: "“Retries no longer send two emails” helps a reviewer more than “update the queue”.",
	},
	{
		title: "Split the rename",
		summary: "Move names in one pull request and behavior in the next.",
		detail: "A reviewer can then check the behavior without forty changed imports.",
	},
	{
		title: "Show the test",
		summary: "Name the case that failed before the change.",
		detail: "Add the command if the test needs a setting.",
	},
	{
		title: "Link the issue",
		summary: "Give the reader a place to find the discussion.",
		detail: "Say in the description what the issue does not cover.",
	},
] as const;

function Slides({ className }: { className?: string }) {
	return (
		<CarouselViewport>
			<CarouselContent>
				{examples.map(({ title, summary, detail }) => (
					<CarouselItem key={title} className={className}>
						<Card size="sm" className="h-full">
							<CardHeader>
								<CardTitle>{title}</CardTitle>
								<CardDescription>{summary}</CardDescription>
							</CardHeader>
							<CardContent>
								<p>{detail}</p>
								<a
									href={`#${title}`}
									className="mt-2 inline-block rounded-sm underline underline-offset-4 focus-visible:outline-2 focus-visible:outline-offset-2 focus-visible:outline-ring"
								>
									Read “{title}”
								</a>
							</CardContent>
						</Card>
					</CarouselItem>
				))}
			</CarouselContent>
		</CarouselViewport>
	);
}

/**
 * The APG carousel pattern without rotation: a named region of slides, with Previous and Next. A press keeps focus on the
 * button, so a person can press it again. The next slide is read out.
 */
const meta = preview.meta({
	component: Carousel,
	subcomponents: {
		CarouselViewport,
		CarouselContent,
		CarouselItem,
		CarouselPrevious,
		CarouselNext,
		CarouselIndicatorGroup,
		CarouselIndicator,
	},
	parameters: { layout: "padded", controls: { include: ["loop", "dir"] } },
	argTypes: { dir: { control: "inline-radio", options: ["ltr", "rtl"] } },
	args: {
		"aria-label": "Pull request examples",
		loop: false,
		dir: "ltr",
		className: "max-w-md",
		onPageChange: fn(),
	},
	render: (args) => (
		<Carousel {...args}>
			{({ page, pageCount }) => (
				<>
					<div className="flex items-center gap-2">
						<h2 className="flex-1 font-medium">Pull request examples</h2>
						{pageCount !== null && (
							<span className="text-sm text-muted-foreground tabular-nums">
								{page} of {pageCount}
							</span>
						)}
						<CarouselPrevious />
						<CarouselNext />
					</div>
					<Slides />
				</>
			)}
		</Carousel>
	),
});

/** Next moves one slide and keeps focus, also on the last slide. The slides out of view leave the tab order. */
export const Default = meta.story({
	play: async ({ args, canvas, userEvent }) => {
		await expect(canvas.getByRole("region", { name: "Pull request examples" })).toBeVisible();
		await canvas.findByText("1 of 4");
		const previous = canvas.getByRole("button", { name: "Previous slide" });
		const next = canvas.getByRole("button", { name: "Next slide" });
		await expect(previous).toHaveAttribute("aria-disabled", "true");
		await userEvent.tab();
		await expect(previous).toHaveFocus();
		await userEvent.tab();
		await expectFocusRing(next);
		await userEvent.keyboard("{Enter}");
		await canvas.findByText("2 of 4");
		await expect(args.onPageChange).toHaveBeenLastCalledWith(
			2,
			expect.objectContaining({ reason: "next-press" }),
		);
		await waitFor(async () =>
			expect(canvas.queryByRole("link", { name: "Read “Explain why”" })).toBeNull(),
		);
		await expect(canvas.getByRole("link", { name: "Read “Split the rename”" })).toBeVisible();
		await userEvent.keyboard("{Enter}{Enter}{Enter}");
		await canvas.findByText("4 of 4");
		await expect(next).toHaveFocus();
		await expect(next).toHaveAttribute("aria-disabled", "true");
	},
});

/** The slides and the disabled button stay readable on a dark page. */
export const DarkMode = meta.story({
	...Default.input,
	globals: { theme: "dark" },
});

/** In the slides, arrow keys move one slide, and Home and End go to the first and the last. Focus moves with the slide. */
export const Keyboard = meta.story({
	play: async ({ args, canvas, userEvent }) => {
		await canvas.findByText("1 of 4");
		canvas.getByRole("link", { name: "Read “Explain why”" }).focus();
		await userEvent.keyboard("{ArrowRight}");
		await canvas.findByText("2 of 4");
		await expect(args.onPageChange).toHaveBeenLastCalledWith(
			2,
			expect.objectContaining({ reason: "list-navigation" }),
		);
		const second = canvas.getByRole("group", { name: "2 of 4" });
		await waitFor(async () => expect(second).toHaveFocus());
		await expectSolidFocusLine(second);
		await userEvent.keyboard("{End}");
		await canvas.findByText("4 of 4");
		await userEvent.keyboard("{Home}");
		await canvas.findByText("1 of 4");
	},
});

/** Indicators go straight to a slide. They are one tab stop, each has the name of its slide, and the wide one is current. */
export const WithIndicators = meta.story({
	render: (args) => (
		<Carousel {...args}>
			<Slides />
			<div className="flex items-center justify-between gap-2">
				<CarouselIndicatorGroup aria-label="Choose an example">
					{examples.map(({ title }, index) => (
						<CarouselIndicator key={title} page={index + 1} aria-label={title} />
					))}
				</CarouselIndicatorGroup>
				<div className="flex gap-2">
					<CarouselPrevious />
					<CarouselNext />
				</div>
			</div>
		</Carousel>
	),
	play: async ({ args, canvas, userEvent }) => {
		const third = await canvas.findByRole("tab", { name: "Show the test" });
		await expectTouchTarget(third);
		await userEvent.click(third);
		await expect(third).toHaveAttribute("aria-selected", "true");
		await expect(args.onPageChange).toHaveBeenLastCalledWith(
			3,
			expect.objectContaining({ reason: "item-press" }),
		);
		await userEvent.keyboard("{ArrowRight}");
		const fourth = canvas.getByRole("tab", { name: "Link the issue" });
		await expectFocusRing(fourth);
		await expect(fourth).toHaveAttribute("aria-selected", "true");
		await expect(canvas.getAllByRole("tab").filter((tab) => tab.tabIndex === 0)).toEqual([fourth]);
		await expect(getComputedStyle(fourth, "::before").width).not.toBe(
			getComputedStyle(third, "::before").width,
		);
	},
});

/** Two slides in a view. `slidesPerPage="auto"` moves by as many as fit, so four slides make two pages. */
export const SeveralInView = meta.story({
	args: { className: "max-w-2xl", slidesPerPage: "auto" },
	render: (args) => (
		<Carousel {...args}>
			{({ page, pageCount }) => (
				<>
					<div className="flex items-center justify-end gap-2">
						{pageCount !== null && (
							<span className="text-sm text-muted-foreground tabular-nums">
								Page {page} of {pageCount}
							</span>
						)}
						<CarouselPrevious aria-label="Previous page" />
						<CarouselNext aria-label="Next page" />
					</div>
					<Slides className="basis-1/2" />
				</>
			)}
		</Carousel>
	),
	play: async ({ canvas, userEvent }) => {
		await canvas.findByText("Page 1 of 2");
		await expect(canvas.getAllByRole("link")).toHaveLength(2);
		await userEvent.click(canvas.getByRole("button", { name: "Next page" }));
		await canvas.findByText("Page 2 of 2");
		await expect(await canvas.findByRole("link", { name: "Read “Link the issue”" })).toBeVisible();
	},
});

/** The edge of the next slide shows that there is more, without a dot or a count. */
export const NextSlideShows = meta.story({
	render: (args) => (
		<Carousel {...args}>
			<div className="flex justify-end gap-2">
				<CarouselPrevious />
				<CarouselNext />
			</div>
			<Slides className="basis-5/6" />
		</Carousel>
	),
	play: async ({ canvas }) => {
		const region = canvas.getByRole("region", { name: "Pull request examples" });
		const second = canvas.getByText("Split the rename").closest('[data-slot="carousel-item"]');
		const edge = region.getBoundingClientRect().right;
		await expect(second?.getBoundingClientRect().left).toBeLessThan(edge);
		await expect(second?.getBoundingClientRect().right).toBeGreaterThan(edge);
	},
});

/** A caller can refuse a change, and the slide stays. */
export const RefusedChange = meta.story({
	args: {
		onPageChange: fn<NonNullable<ComponentProps<typeof Carousel>["onPageChange"]>>(
			(_page, details) => {
				details.cancel();
			},
		),
	},
	play: async ({ args, canvas, userEvent }) => {
		await canvas.findByText("1 of 4");
		await userEvent.click(canvas.getByRole("button", { name: "Next slide" }));
		await expect(args.onPageChange).toHaveBeenCalledWith(2, expect.anything());
		await expect(canvas.getByText("1 of 4")).toBeVisible();
	},
});

/** In a right-to-left page the next slide comes from the left. Left arrow goes forward, and the button icons turn around. */
export const RightToLeft = meta.story({
	args: { dir: "rtl" },
	play: async ({ canvas, userEvent }) => {
		await canvas.findByText("1 of 4");
		canvas.getByRole("link", { name: "Read “Explain why”" }).focus();
		await userEvent.keyboard("{ArrowLeft}");
		await canvas.findByText("2 of 4");
		const previous = canvas.getByRole("button", { name: "Previous slide" });
		const next = canvas.getByRole("button", { name: "Next slide" });
		await expect(next.getBoundingClientRect().left).toBeLessThan(
			previous.getBoundingClientRect().left,
		);
	},
});

/** A full-width slide at 320 px leaves space for focus even on an unpadded page. */
export const Reflow = meta.story({
	parameters: { layout: "fullscreen" },
	globals: { viewport: { value: "reflow" } },
	play: async ({ canvas }) => {
		await canvas.findByText("1 of 4");
		await expectNoPageOverflow();
		await expect(canvas.getAllByRole("link")).toHaveLength(1);
	},
});
