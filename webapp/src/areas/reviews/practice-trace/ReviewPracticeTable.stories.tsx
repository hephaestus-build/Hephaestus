import { expect, fn, screen, within } from "storybook/test";
import preview from "#.storybook/preview";

import { ROW_LINK_CLASS, RowLinkArrow } from "@/areas/reviews/vocabulary/PracticeTable";
import { InlineLink } from "@/components/ui/inline-link";
import { groups, packagingGroup } from "@/stories/practice-profile-story-mock-data";
import { daysBefore } from "@/stories/story-clock";

import { notMetOwnResult as notMet, ownItemTrace, ownResults, reusedOwnResult } from "./fixtures";
import { ReviewPracticeTable, ReviewPracticeTableSkeleton } from "./ReviewPracticeTable";

const GROUP_OF_PRACTICE: Record<string, string> = {
	"thin-controllers": "review-ready-work",
	"descriptive-pull-requests": "review-ready-work",
	"product-language": "communication",
};

const groupOf = (practiceSlug: string) =>
	groups.find((group) => group.slug === GROUP_OF_PRACTICE[practiceSlug]);

const meta = preview.meta({
	component: ReviewPracticeTable,
	parameters: { layout: "padded" },
	args: {
		results: ownResults,
		reviewId: ownItemTrace.review.id,
		groupOf,
		filters: {},
		onFiltersChange: fn(),
		onOpenPractice: fn(),
		observationLink: (result) => (
			<InlineLink
				href={`#observation-${result.id}`}
				tone="action"
				className={ROW_LINK_CLASS}
				aria-label={`Open observation for ${result.practiceName}`}
			>
				Open observation
				<RowLinkArrow />
			</InlineLink>
		),
		earlierReviewLink: () => <InlineLink href="#earlier">Open the earlier review</InlineLink>,
		emptyMessage: "This review recorded no observation about you.",
	},
	argTypes: {
		results: { control: false },
		groupOf: { control: false },
		earlierReviewLink: { control: false },
	},
});

/**
 * With a link to each observation in its practice, the Observation column holds only the link:
 * the practice level shows the words, problems and next steps.
 */
export const Default = meta.story({
	play: async ({ canvas }) => {
		await expect(
			canvas.getByRole("link", { name: `Open observation for ${notMet.practiceName}` }),
		).toBeVisible();
		await expect(
			canvas.queryByText("Two controllers query the database directly"),
		).not.toBeInTheDocument();
		await expect(canvas.queryByText("2 problems")).not.toBeInTheDocument();
		await expect(canvas.queryByText("Major")).not.toBeInTheDocument();
		// The practices stand under a gray heading per group, groups by name: no row repeats its group.
		const table = canvas.getByRole("table", { name: "Every practice in this review" });
		const headings = [...table.querySelectorAll("th[scope=rowgroup]")].map(
			(heading) => heading.textContent,
		);
		await expect(headings).toStrictEqual([
			"Communicating in the open",
			"Packaging work for review",
		]);
		await expect(canvas.queryByText("in")).not.toBeInTheDocument();
		const thinRow = canvas.getByRole("button", { name: notMet.practiceName }).closest("tbody");
		await expect(thinRow?.querySelector("th")).toHaveTextContent("Packaging work for review");
		// The group's name at the size of a feedback card's group name.
		const groupName = canvas.getByText("Packaging work for review");
		await expect(getComputedStyle(groupName).fontSize).toBe("14px");
	},
});

/** Without such a link, the column names the observation and counts its problems. */
export const WithoutObservationLinks = meta.story({
	args: { observationLink: undefined },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Two controllers query the database directly")).toBeVisible();
		await expect(canvas.getByText("2 problems")).toBeVisible();
	},
});

/** Long names wrap on a phone. A group named `__all` is a real choice, separate from All groups. */
export const GroupOnPhone = meta.story({
	globals: { viewport: { value: "reflow" } },
	args: {
		groupOf: (slug) => ({
			...packagingGroup,
			name:
				slug === "thin-controllers"
					? "__all"
					: "Work that is ready for review and explains itself to its reviewers",
		}),
	},
	play: async ({ canvas, userEvent, args }) => {
		const trigger = canvas.getByRole("combobox", { name: "Group" });
		await expect(trigger).toHaveTextContent("All groups");
		await userEvent.click(trigger);
		const option = await screen.findByRole("option", { name: /^Work that is ready/u });
		const label = within(option).getByText(/^Work that is ready/u);
		await expect(label.scrollWidth).toBeLessThanOrEqual(label.clientWidth);
		await expect(label.scrollHeight).toBeLessThanOrEqual(label.clientHeight);
		await userEvent.click(screen.getByRole("option", { name: "__all" }));
		await expect(args.onFiltersChange).toHaveBeenCalledWith({ group: "__all" });
	},
});

/** Clearing the group keeps the practice filter. */
export const ClearGroup = meta.story({
	args: { filters: { group: "Packaging work for review", practice: "controller" } },
	play: async ({ canvas, userEvent, args }) => {
		await userEvent.click(canvas.getByRole("combobox", { name: "Group" }));
		await userEvent.click(await screen.findByRole("option", { name: "All groups" }));
		await expect(args.onFiltersChange).toHaveBeenCalledWith({
			group: undefined,
			practice: "controller",
		});
	},
});

/** The Outcome head is plain words: the rows keep the review's order and the filter narrows them. */
export const FilterByOutcome = meta.story({
	args: { filters: { outcome: ["NOT_MET"] } },
	play: async ({ canvas, userEvent, args }) => {
		await expect(
			canvas.queryByRole("button", { name: /Show problems first/u }),
		).not.toBeInTheDocument();
		await expect(canvas.getByRole("columnheader", { name: "Outcome" })).not.toHaveAttribute(
			"aria-sort",
		);
		await expect(canvas.getByText(notMet.practiceName)).toBeVisible();
		await expect(canvas.queryByText("Product language")).not.toBeInTheDocument();
		await expect(canvas.queryByText("Descriptive pull requests")).not.toBeInTheDocument();
		// The admin Observations tab's Outcome facet, with its Reset.
		await userEvent.click(canvas.getByRole("button", { name: /^Reset/u }));
		await expect(args.onFiltersChange).toHaveBeenCalledWith({});
	},
});

/** A press anywhere on a row follows its Open observation link; a press on the pill is the pill's. */
export const RowOpensItsObservation = meta.story({
	play: async ({ canvas, userEvent, args }) => {
		const link = canvas.getByRole("link", { name: `Open observation for ${notMet.practiceName}` });
		const row = link.closest("tr");
		if (row === null) {
			throw new Error("The link sits in a row.");
		}
		let followed = 0;
		link.addEventListener("click", (event) => {
			event.preventDefault();
			followed += 1;
		});
		const outcomeCell = row.querySelector("td");
		if (outcomeCell === null) {
			throw new Error("The row has cells.");
		}
		await userEvent.click(outcomeCell);
		await expect(followed).toBe(1);
		await userEvent.click(within(row).getByRole("button", { name: notMet.practiceName }));
		await expect(followed).toBe(1);
		await expect(args.onOpenPractice).toHaveBeenCalledWith(notMet.practiceSlug);
	},
});

/**
 * Back from an observation, its row is the one marked with the accent bar on its leading edge, and
 * says it is the current one.
 */
export const MarksTheObservationOpenedLast = meta.story({
	play: async ({ canvas, userEvent }) => {
		const link = canvas.getByRole("link", { name: `Open observation for ${notMet.practiceName}` });
		link.addEventListener("click", (event) => event.preventDefault());
		const row = link.closest("tr");
		if (row === null) {
			throw new Error("The link sits in a row.");
		}
		await expect(row).not.toHaveAttribute("aria-current");
		await userEvent.click(link);
		await expect(row).toHaveAttribute("aria-current", "true");
		const bar = getComputedStyle(row.querySelector("th") ?? row, "::before");
		await expect(bar.backgroundColor).not.toBe("rgba(0, 0, 0, 0)");
		// Another observation opened from its row takes the mark over.
		const other = canvas
			.getByRole("link", { name: "Open observation for Descriptive pull requests" })
			.closest("tr");
		other
			?.querySelector("[data-observation-link] a")
			?.addEventListener("click", (event) => event.preventDefault());
		const otherCell = other?.querySelector("th");
		if (otherCell === null || otherCell === undefined) {
			throw new Error("Expected the other row.");
		}
		await userEvent.click(otherCell);
		await expect(other).toHaveAttribute("aria-current", "true");
		await expect(row).not.toHaveAttribute("aria-current");
	},
});

/** After a reload with the observation open over the review, its row is marked from the address. */
export const MarksTheObservationFromTheAddress = meta.story({
	args: { openedObservationId: notMet.id },
	play: async ({ canvas }) => {
		const row = canvas
			.getByRole("link", { name: `Open observation for ${notMet.practiceName}` })
			.closest("tr");
		await expect(row).toHaveAttribute("aria-current", "true");
	},
});

export const ReusedFromAnEarlierReview = meta.story({
	args: { results: [reusedOwnResult] },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("link", { name: "Open the earlier review" })).toBeVisible();
	},
});

export const MarkedIncorrect = meta.story({
	args: { results: [{ ...notMet, markedIncorrectAt: daysBefore(1) }] },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Marked incorrect")).toBeVisible();
	},
});

export const ExactObservationLink = meta.story({
	play: async ({ canvas }) => {
		await expect(
			canvas.getByRole("link", { name: `Open observation for ${notMet.practiceName}` }),
		).toHaveAttribute("href", `#observation-${notMet.id}`);
		await expect(canvas.queryByRole("button", { name: /^Show evidence/u })).toBeNull();
	},
});

export const Filtered = meta.story({
	args: { filters: { practice: "thin" } },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Thin controllers")).toBeVisible();
		await expect(canvas.queryByText("Product language")).not.toBeInTheDocument();
	},
});

export const NarrowViewport = meta.story({
	globals: { viewport: { value: "reflow" } },
	parameters: { chromatic: { viewports: [320] } },
});

export const Empty = meta.story({
	args: { results: [] },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("This review recorded no observation about you.")).toBeVisible();
	},
});

export const Loading = meta.story({
	render: () => <ReviewPracticeTableSkeleton rows={3} />,
	play: async ({ canvas }) => {
		await expect(
			canvas.getByRole("table", { name: "Every practice in this review" }),
		).toHaveAttribute("aria-busy", "true");
	},
});
