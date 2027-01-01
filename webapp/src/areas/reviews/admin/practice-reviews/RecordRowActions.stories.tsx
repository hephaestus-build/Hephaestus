import { expect, fn, screen, within } from "storybook/test";
import preview from "#.storybook/preview";

import { expectNoPageOverflow } from "@/stories/reflow";

import { RecordRowActions } from "./RecordRowActions";
import { REQUEST_BLOCKED } from "./RequestReviewAction";

const REVIEW_ID = "11111111-1111-1111-1111-111111111111";
const MENU = { name: "Actions for review of Hephaestus#1423, 3:35 pm" };

/**
 * The menu at the end of a row of Reviews, Checks, Findings and Feedback. Track reads and writes the
 * address, so a story starts the router at the address it shows.
 */
const meta = preview.meta({
	component: RecordRowActions,
	parameters: { layout: "centered" },
	args: {
		rowId: REVIEW_ID,
		record: { kind: "review", id: REVIEW_ID },
		name: "review of Hephaestus#1423, 3:35 pm",
	},
});

/** Each action says in words what it does. */
export const Default = meta.story({
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", MENU));
		// The menu has the name of its button.
		const menu = within(await screen.findByRole("menu", MENU));
		await expect(menu.getAllByRole("menuitem").map((item) => item.textContent)).toEqual([
			"TrackNarrows the lists here to the records of its review or work.",
			"Show traceHow this came about, from the work through the review to the feedback.",
		]);
		await expect(menu.getByRole("menuitem", { name: /^Show trace/u })).toHaveAttribute("href");
	},
});

/** From the keyboard: Enter opens the menu on Track, and the choice gives the focus back to the row. */
export const TrackFromTheKeyboard = meta.story({
	play: async ({ canvas, userEvent }) => {
		const trigger = canvas.getByRole("button", MENU);
		trigger.focus();
		await userEvent.keyboard("{Enter}");
		const track = within(await screen.findByRole("menu")).getByRole("menuitem", {
			name: /^Track/u,
		});
		await expect(track).toHaveFocus();
		await userEvent.keyboard("{Enter}");
		await expect(trigger).toHaveFocus();
		// The address now holds the review, which the menu reads back.
		await userEvent.keyboard("{Enter}");
		await expect(
			within(await screen.findByRole("menu")).getByRole("menuitem", { name: /^Stop tracking/u }),
		).toHaveFocus();
	},
});

/** The selection in the address is this row's: the menu says so in its name and offers to stop. */
export const Tracked = meta.story({
	parameters: { router: { initialUrl: `/?reviewId=${REVIEW_ID}&selected=true` } },
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: `${MENU.name}, tracked` }));
		const stop = within(await screen.findByRole("menu")).getByRole("menuitem", {
			name: "Stop tracking The lists no longer narrow to its review or work. Filters stay.",
		});
		await userEvent.click(stop);
		await userEvent.click(canvas.getByRole("button", MENU));
		await expect(
			within(await screen.findByRole("menu")).getByRole("menuitem", { name: /^Track/u }),
		).toBeVisible();
	},
});

/** Another record is tracked: this row still offers Track. */
export const AnotherRecordTracked = meta.story({
	parameters: {
		router: {
			initialUrl: `/?reviewId=${REVIEW_ID}&checkId=22222222-2222-2222-2222-222222222222&selected=true`,
		},
	},
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", MENU));
		await expect(
			within(await screen.findByRole("menu")).getByRole("menuitem", { name: /^Track/u }),
		).toBeVisible();
	},
});

/** A row that names work asks for a new review of it, with no dialog. */
export const RequestReview = meta.story({
	args: { request: { onRequest: fn() } },
	play: async ({ args, canvas, userEvent }) => {
		const trigger = canvas.getByRole("button", MENU);
		await userEvent.click(trigger);
		const item = within(await screen.findByRole("menu")).getByRole("menuitem", {
			name: "Request review Asks for a new review of this work now.",
		});
		// A browser assistant asks the person before it starts a review (ADR 0170).
		await expect(item).toHaveAttribute("data-agent-confirm", "Starts a new review of this work.");
		await userEvent.click(item);
		await expect(args.request?.onRequest).toHaveBeenCalledOnce();
		await expect(screen.queryByRole("alertdialog")).toBeNull();
		await expect(trigger).toHaveFocus();
	},
});

/** While the ask is in flight, the action says so and asks nothing more. */
export const Requesting = meta.story({
	args: { request: { onRequest: fn(), requesting: true } },
	play: async ({ args, canvas, userEvent }) => {
		const trigger = canvas.getByRole("button", MENU);
		trigger.focus();
		await userEvent.keyboard("{Enter}{ArrowDown}{ArrowDown}");
		const item = within(await screen.findByRole("menu")).getByRole("menuitem", {
			name: /^Requesting review…/u,
		});
		await expect(item).toHaveFocus();
		await expect(item).toHaveAttribute("aria-disabled", "true");
		await userEvent.keyboard("{Enter}");
		await expect(args.request?.onRequest).not.toHaveBeenCalled();
	},
});

/** While a review of the work is queued or running, the action stays and says why. */
export const RequestBlocked = meta.story({
	args: { request: { onRequest: fn(), blocked: REQUEST_BLOCKED.active } },
	play: async ({ args, canvas, userEvent }) => {
		const trigger = canvas.getByRole("button", MENU);
		trigger.focus();
		await userEvent.keyboard("{Enter}{ArrowDown}{ArrowDown}");
		const menu = within(await screen.findByRole("menu"));
		const item = menu.getByRole("menuitem", { name: "Request review" });
		// A keyboard reaches the refused action, and so its reason.
		await expect(item).toHaveFocus();
		await expect(item).toHaveAttribute("aria-disabled", "true");
		await expect(item).toHaveAccessibleDescription(REQUEST_BLOCKED.active);
		// The item fades as a whole, so the reason stands outside it.
		await expect(item).not.toContainElement(menu.getByText(REQUEST_BLOCKED.active));
		await userEvent.keyboard("{Enter}");
		await expect(args.request?.onRequest).not.toHaveBeenCalled();
	},
});

/** Work of a kind nobody can ask about names the kinds that can be asked about. */
export const KindNobodyCanAskAbout = meta.story({
	args: { request: {} },
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", MENU));
		const item = within(await screen.findByRole("menu")).getByRole("menuitem", {
			name: "Request review",
		});
		await expect(item).toHaveAttribute("aria-disabled", "true");
		await expect(item).toHaveAccessibleDescription(REQUEST_BLOCKED.kind);
	},
});

/** A problem row has no record of its own to track when its Check is unknown: the trace stays. */
export const WithoutTrack = meta.story({
	args: { record: { kind: "problem", id: "33333333-3333-3333-3333-333333333333" } },
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", MENU));
		const menu = within(await screen.findByRole("menu"));
		await expect(menu.getAllByRole("menuitem")).toHaveLength(1);
		menu.getByRole("menuitem", { name: /^Show trace/u });
	},
});

/** At 320 px the open menu stays inside the page. */
export const OnPhone = meta.story({
	args: { request: { onRequest: fn(), blocked: REQUEST_BLOCKED.repository } },
	globals: { viewport: { value: "reflow" } },
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", MENU));
		const menu = await screen.findByRole("menu");
		await expect(menu.getBoundingClientRect().left).toBeGreaterThanOrEqual(0);
		await expect(menu.getBoundingClientRect().right).toBeLessThanOrEqual(window.innerWidth);
		await expectNoPageOverflow();
	},
});
