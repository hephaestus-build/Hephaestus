import { CircleAlertIcon, CircleCheckIcon } from "lucide-react";
import { expect, fn, mocked, screen, userEvent, waitFor, within } from "storybook/test";
import preview from "#.storybook/preview";

import { expectSettledVisible } from "@/stories/overlay";
import { Stateful } from "@/stories/stateful";

import { FacetMultiSelect, type FacetMultiSelectProps } from "./FacetMultiSelect";

const eventTypes = [
	{ value: "LOGIN_SUCCESS", label: "Sign-in succeeded" },
	{ value: "LOGIN_FAILURE", label: "Sign-in failed" },
	{ value: "ROLE_CHANGED", label: "Role changed" },
	{ value: "FEATURE_FLAG_CHANGED", label: "Feature flag changed" },
];

const workspaces = [
	{ value: 10, label: "Teaching team", description: "teaching" },
	{ value: 11, label: "Research team", description: "research" },
	{ value: 12, label: "Ärztliche Fortbildung", description: "aerzte" },
];

/** The selection follows each change, as on a filter bar, so a play sees the list it produced. */
function ControlledFacet<TValue extends string | number>(props: FacetMultiSelectProps<TValue>) {
	return (
		<Stateful initial={props.selected}>
			{(selected, setSelected) => (
				<FacetMultiSelect
					{...props}
					selected={selected}
					onChange={(values, details) => {
						setSelected(values);
						props.onChange(values, details);
					}}
				/>
			)}
		</Stateful>
	);
}

/** What UI SDK last told screen readers. */
function announced() {
	return document.querySelector("[data-ui-sdk-announcer]")?.textContent;
}

function verticalCenter(element: Element | null) {
	const { top = Number.NaN, height = Number.NaN } = element?.getBoundingClientRect() ?? {};
	return top + height / 2;
}

const meta = preview.meta({
	component: FacetMultiSelect,
	parameters: { layout: "centered" },
	args: {
		title: "Event",
		options: eventTypes,
		selected: [],
		onChange: fn(),
	},
	decorators: [
		(Story) => (
			<div className="w-72">
				<Story />
			</div>
		),
	],
});

/** With no choice, the facet's title keeps the text color around it: it is a name, not a placeholder. */
export const Empty = meta.story({
	play: async ({ canvas, canvasElement }) => {
		const title = within(canvas.getByRole("combobox", { name: "Event" })).getByText("Event");
		await expect(getComputedStyle(title).color).toBe(getComputedStyle(canvasElement).color);
	},
});

export const TwoSelected = meta.story({
	args: { selected: ["LOGIN_SUCCESS", "ROLE_CHANGED"] },
	play: async ({ canvas }) => {
		const trigger = canvas.getByRole("combobox", { name: "Event" });
		await expect(within(trigger).getByText("Role changed")).toBeVisible();
		const clear = canvas.getByRole("button", { name: "Clear event" });
		await expect(
			within(trigger).getByText("Role changed").getBoundingClientRect().right,
		).toBeLessThanOrEqual(clear.getBoundingClientRect().left);
	},
});

export const ManySelected = meta.story({
	args: { selected: ["LOGIN_SUCCESS", "LOGIN_FAILURE", "ROLE_CHANGED"] },
	play: async ({ canvas }) => {
		const trigger = canvas.getByRole("combobox", { name: "Event" });
		await expect(within(trigger).getByText("3 selected")).toBeVisible();
	},
});

/** An option carries the icon its status badge carries elsewhere, centered on the row when chosen too. */
export const WithIcons = meta.story({
	args: {
		title: "Outcome",
		options: [
			{
				value: "MET",
				label: "Met",
				icon: CircleCheckIcon,
				iconClassName: "text-success-foreground",
			},
			{
				value: "NOT_MET",
				label: "Not met",
				icon: CircleAlertIcon,
				iconClassName: "text-destructive",
			},
		],
		selected: ["NOT_MET"],
	},
	play: async ({ canvas }) => {
		await userEvent.click(canvas.getByRole("combobox", { name: "Outcome" }));
		for (const name of ["Met", "Not met"]) {
			const option = await screen.findByRole("option", { name });
			await expect(verticalCenter(option.querySelector("svg"))).toBeCloseTo(
				verticalCenter(option),
				0,
			);
		}
	},
});

/** An option longer than the list ends in "…" inside its row, clear of its check mark. */
export const LongOption = meta.story({
	args: {
		title: "Practice",
		options: [
			{
				value: "explain-the-ask",
				label: "Review comments explain the ask and say what a good answer looks like",
				description: "Collaboration",
			},
			{ value: "thin-controllers", label: "Thin controllers", description: "Code quality" },
		],
		selected: ["explain-the-ask"],
	},
	play: async ({ canvas }) => {
		await userEvent.click(canvas.getByRole("combobox", { name: "Practice" }));
		const option = await screen.findByRole("option", { name: /^Review comments/u });
		const text = within(option).getByText(/^Review comments/u);
		const check = option.querySelector("[data-slot='select-item-indicator']");
		await expect(text.getBoundingClientRect().right).toBeLessThanOrEqual(
			check?.getBoundingClientRect().left ?? Number.NaN,
		);
		await expect(text).toHaveTextContent(/good answer looks like/u);
		await expect(text.scrollWidth).toBeLessThanOrEqual(text.clientWidth);
		await expect(text.getClientRects()[0]?.height).toBeGreaterThan(20);
	},
});

/** In a low window only the options scroll: the search field stays in view down to the last option. */
export const LowWindow = meta.story({
	globals: { viewport: { value: "zoom200" } },
	parameters: { layout: "fullscreen" },
	decorators: [
		(Story) => (
			<div className="pt-56">
				<Story />
			</div>
		),
	],
	args: {
		title: "Week",
		options: Array.from({ length: 14 }, (_, index) => ({
			value: `week-${index + 1}`,
			label: `Week ${index + 1}`,
		})),
	},
	play: async ({ canvas }) => {
		await userEvent.click(canvas.getByRole("combobox", { name: "Week" }));
		const search = await screen.findByRole("combobox", { name: "Search week options" });
		const list = screen.getByRole("listbox", { name: "Week options" });
		const last = screen.getByRole("option", { name: "Week 14" });
		await waitFor(async () => expect(search).toHaveFocus());
		// The low window must shorten the list (`max-h-72`) before the keys scroll it.
		await waitFor(async () => expect(list.clientHeight).toBeLessThan(288));
		await userEvent.keyboard("{ArrowDown}".repeat(13));
		await waitFor(async () => expect(last).toHaveAttribute("data-highlighted"));
		await expect(list.scrollTop).toBeGreaterThan(0);
		const popup = search.closest("[data-slot='select-content']");
		await expect(last.getBoundingClientRect().bottom).toBeLessThanOrEqual(
			popup?.getBoundingClientRect().bottom ?? Number.NaN,
		);
		// A scroll over the popup moves nothing but the options.
		popup?.scrollTo({ top: popup.scrollHeight });
		await expect(search.getBoundingClientRect().top).toBeGreaterThanOrEqual(
			popup?.getBoundingClientRect().top ?? Number.NaN,
		);
	},
});

export const FieldVariant = meta.story({
	args: {
		variant: "field",
		title: "Workspaces",
		options: workspaces,
		selected: [11],
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("combobox", { name: "Workspaces" })).toHaveTextContent(
			"Workspaces: Research team",
		);
	},
});

/** Loading: the caller keeps the facet shut until its options arrive. */
export const Disabled = meta.story({
	args: { disabled: true, selected: ["LOGIN_SUCCESS"] },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("combobox", { name: "Event" })).toBeDisabled();
	},
});

export const NoOptions = meta.story({
	args: { variant: "field", title: "Workspaces", options: [], emptyLabel: "No workspaces yet" },
	play: async ({ canvas, canvasElement }) => {
		const trigger = canvas.getByRole("combobox", { name: "Workspaces" });
		const title = within(trigger).getByText("Workspaces");
		await expect(getComputedStyle(title).color).toBe(getComputedStyle(canvasElement).color);
		await userEvent.click(trigger);
		await expectSettledVisible(await screen.findByText("No workspaces yet"));
	},
});

/** The options failed to load: the caller says so where the options would be. */
export const OptionsFailedToLoad = meta.story({
	args: {
		variant: "field",
		title: "Workspaces",
		options: [],
		emptyLabel: "We could not load workspaces",
	},
	play: async ({ canvas }) => {
		await userEvent.click(canvas.getByRole("combobox", { name: "Workspaces" }));
		await expectSettledVisible(await screen.findByText("We could not load workspaces"));
	},
});

/** The options load as the list opens. A list that loads is not an empty one. */
export const LoadingOptions = meta.story({
	args: { title: "Person", options: [], status: { status: "loading" }, onOpen: fn() },
	play: async ({ args, canvas }) => {
		await expect(args.onOpen).not.toHaveBeenCalled();
		await userEvent.click(canvas.getByRole("combobox", { name: "Person" }));
		await expect(args.onOpen).toHaveBeenCalledOnce();
		await expectSettledVisible(await screen.findByText("Loading…"));
		await expect(screen.queryByText(/No matches/u)).toBeNull();
	},
});

/** The options could not load. The list says so, and what is chosen stays. */
export const FailedOptions = meta.story({
	args: {
		title: "Person",
		options: [{ value: "ada", label: "Ada Lovelace" }],
		selected: ["ada"],
		status: { status: "error", failure: "We could not load people." },
	},
	play: async ({ canvas }) => {
		await userEvent.click(canvas.getByRole("combobox", { name: "Person" }));
		await expectSettledVisible(await screen.findByText("We could not load people."));
		await expect(
			screen.getByRole("option", { name: "Ada Lovelace", selected: true }),
		).toBeVisible();
	},
});

/** The server searches, so the list shows every option that it gets. */
export const SearchOnTheServer = meta.story({
	args: {
		title: "Person",
		options: [{ value: "ada", label: "Ada Lovelace" }],
		search: { query: "", onQueryChange: fn(), found: ["ada"] },
	},
	render: (args) => (
		<Stateful initial="">
			{(query, setQuery) => (
				<FacetMultiSelect
					{...args}
					search={{
						query,
						found: ["ada"],
						onQueryChange: (next) => {
							setQuery(next);
							args.search?.onQueryChange(next);
						},
					}}
				/>
			)}
		</Stateful>
	),
	play: async ({ args, canvas }) => {
		await userEvent.click(canvas.getByRole("combobox", { name: "Person" }));
		await userEvent.type(
			await screen.findByRole("combobox", { name: "Search person options" }),
			"countess",
		);
		await expect(args.search?.onQueryChange).toHaveBeenLastCalledWith("countess");
		await expect(screen.getByRole("option", { name: "Ada Lovelace" })).toBeVisible();
	},
});

/** While the server searches, a chosen option that it did not find hides, and slow results are announced. */
export const SlowSearchOnTheServer = meta.story({
	args: {
		title: "Person",
		selected: ["ada"],
		options: [
			{ value: "ada", label: "Ada Lovelace" },
			{ value: "grace", label: "Grace Hopper" },
		],
	},
	render: (args) => (
		<Stateful initial={{ query: "", found: true }}>
			{({ query, found }, set) => (
				<>
					<FacetMultiSelect
						{...args}
						options={found ? args.options : args.options.slice(0, 1)}
						status={{ status: found ? "ready" : "loading" }}
						search={{
							query,
							found: found ? ["grace"] : [],
							onQueryChange: (next) => set({ query: next, found: next === "" }),
						}}
					/>
					<button type="button" onClick={() => set({ query, found: true })}>
						Answer the search
					</button>
				</>
			)}
		</Stateful>
	),
	play: async ({ canvas }) => {
		const answer = canvas.getByRole("button", { name: "Answer the search" });
		await userEvent.click(canvas.getByRole("combobox", { name: "Person" }));
		await expectSettledVisible(await screen.findByRole("option", { name: "Ada Lovelace" }));
		await userEvent.type(screen.getByRole("combobox", { name: "Search person options" }), "grace");
		await expect(screen.queryByRole("option")).toBeNull();
		await waitFor(async () => expect(announced()).toMatch(/loading/iu));
		answer.click();
		await screen.findByRole("option", { name: "Grace Hopper" });
		await expect(screen.queryByRole("option", { name: "Ada Lovelace" })).toBeNull();
		await waitFor(async () => expect(announced()).toMatch(/1/u));
	},
});

/** An address can name a value that no option has. It stays in view, and the reader can remove it. */
export const UnknownValue = meta.story({
	args: { selected: ["ROLE_CHANGED", "gone"], unknownLabel: "Unknown event" },
	render: (args) => <ControlledFacet {...args} />,
	play: async ({ args, canvas }) => {
		const trigger = canvas.getByRole("combobox", { name: "Event" });
		await expect(within(trigger).getByText("Unknown event")).toBeVisible();
		await userEvent.click(trigger);
		await userEvent.click(await screen.findByRole("option", { name: "Unknown event" }));
		await expect(mocked(args.onChange).mock.lastCall?.[0]).toStrictEqual(["ROLE_CHANGED"]);
	},
});

export const AccentInsensitiveSearch = meta.story({
	args: {
		variant: "field",
		title: "Workspaces",
		options: workspaces,
	},
	play: async ({ canvas }) => {
		await userEvent.click(canvas.getByRole("combobox", { name: "Workspaces" }));
		await userEvent.type(await screen.findByPlaceholderText("Search…"), "arztliche");
		const options = within(await screen.findByRole("listbox", { name: "Workspaces options" }));
		await expectSettledVisible(await options.findByRole("option", { name: /Ärztliche/u }));
		await expect(options.queryByRole("option", { name: /Teaching/u })).toBeNull();
	},
});

/** The description is search text too: two workspaces can share a display name. */
export const SearchesTheDescription = meta.story({
	args: {
		variant: "field",
		title: "Workspaces",
		options: workspaces,
	},
	play: async ({ canvas }) => {
		await userEvent.click(canvas.getByRole("combobox", { name: "Workspaces" }));
		await userEvent.type(await screen.findByRole("combobox", { name: /^Search/u }), "research");
		const options = within(await screen.findByRole("listbox", { name: "Workspaces options" }));
		await expectSettledVisible(await options.findByRole("option", { name: /Research team/u }));
		await expect(options.getAllByRole("option")).toHaveLength(1);
	},
});

export const SelectsAnOption = meta.story({
	play: async ({ args, canvas }) => {
		await userEvent.click(canvas.getByRole("combobox", { name: "Event" }));
		await userEvent.click(await screen.findByRole("option", { name: "Sign-in succeeded" }));
		await expect(mocked(args.onChange).mock.lastCall?.[0]).toStrictEqual(["LOGIN_SUCCESS"]);
		await expect(mocked(args.onChange).mock.lastCall?.[1].reason).toBe("item-press");
	},
});

/** A numeric value, such as a workspace id, comes back as the number it went in as. */
export const NumericValues = meta.story({
	args: { variant: "field", title: "Workspaces", options: workspaces },
	play: async ({ args, canvas }) => {
		await userEvent.click(canvas.getByRole("combobox", { name: "Workspaces" }));
		await userEvent.click(await screen.findByRole("option", { name: /Teaching team/u }));
		await expect(mocked(args.onChange).mock.lastCall?.[0]).toStrictEqual([10]);
	},
});

/** Choosing toggles an option and keeps the list open for the next one. */
export const ChoosesSeveral = meta.story({
	render: (args) => <ControlledFacet {...args} />,
	play: async ({ args, canvas }) => {
		await userEvent.click(canvas.getByRole("combobox", { name: "Event" }));
		const listbox = await screen.findByRole("listbox", { name: "Event options" });
		await userEvent.click(within(listbox).getByRole("option", { name: "Sign-in failed" }));
		await userEvent.click(within(listbox).getByRole("option", { name: "Role changed" }));
		await expect(args.onChange).toHaveBeenLastCalledWith(
			["LOGIN_FAILURE", "ROLE_CHANGED"],
			expect.objectContaining({ reason: "item-press" }),
		);
		await expect(
			within(listbox).getByRole("option", { name: "Role changed", selected: true }),
		).toBeVisible();
		await userEvent.click(within(listbox).getByRole("option", { name: "Sign-in failed" }));
		await expect(args.onChange).toHaveBeenLastCalledWith(
			["ROLE_CHANGED"],
			expect.objectContaining({ reason: "item-press" }),
		);
	},
});

/**
 * Clear sits beside the facet, so Tab reaches it: Tab inside the list closes the list. It is a change
 * of its own, and focus goes back to the facet.
 */
export const ClearsTheSelection = meta.story({
	args: { selected: ["LOGIN_SUCCESS"] },
	render: (args) => <ControlledFacet {...args} />,
	play: async ({ args, canvas }) => {
		const trigger = canvas.getByRole("combobox", { name: "Event" });
		const clear = canvas.getByRole("button", { name: "Clear event" });
		await userEvent.tab();
		await expect(trigger).toHaveFocus();
		await userEvent.tab();
		await expect(clear).toHaveFocus();
		await userEvent.keyboard("{Enter}");
		await expect(args.onChange).toHaveBeenLastCalledWith(
			[],
			expect.objectContaining({ reason: "clear-press" }),
		);
		await expect(screen.queryByRole("listbox")).toBeNull();
		await expect(canvas.queryByRole("button", { name: "Clear event" })).toBeNull();
		await expect(trigger).toHaveFocus();
	},
});

/** Escape closes the list, and focus goes back to the facet that opened it. */
export const EscapeReturnsFocus = meta.story({
	play: async ({ canvas }) => {
		const trigger = canvas.getByRole("combobox", { name: "Event" });
		await userEvent.click(trigger);
		const search = await screen.findByRole("combobox", { name: "Search event options" });
		await waitFor(async () => expect(search).toHaveFocus());
		await userEvent.type(search, "role");
		await userEvent.keyboard("{Escape}");
		await waitFor(async () => expect(screen.queryByRole("listbox")).toBeNull());
		await expect(trigger).toHaveFocus();
		await userEvent.click(trigger);
		await expect(await screen.findByRole("combobox", { name: "Search event options" })).toHaveValue(
			"",
		);
	},
});

export const OneLongSelection = meta.story({
	args: {
		title: "Work",
		options: [{ value: "outline.document", label: "Documents and chapters" }],
		selected: ["outline.document"],
	},
	play: async ({ canvas }) => {
		const text = canvas.getByText("Documents and chapters");
		await expect(text).toBeVisible();
		await expect(text.scrollWidth).toBeLessThanOrEqual(text.clientWidth);
		await expect(text.getBoundingClientRect().right).toBeLessThanOrEqual(
			canvas.getByRole("button", { name: "Clear work" }).getBoundingClientRect().left,
		);
	},
});

export const FormattedChoice = meta.story({
	args: {
		variant: "field",
		options: [
			{ value: "ROLE_CHANGED", label: "Role changed", content: <strong>Role changed</strong> },
		],
		selected: ["ROLE_CHANGED"],
	},
	play: async ({ canvas }) => {
		const trigger = canvas.getByRole("combobox", { name: "Event" });
		await expect(trigger.querySelector("strong")).toBeVisible();
		await userEvent.click(trigger);
		const choice = await screen.findByRole("option", { name: "Role changed" });
		await expect(choice.querySelector("strong")).toBeVisible();
	},
});
