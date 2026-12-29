import type { StoryContext } from "@storybook/react-vite";
import { expect, fn, waitFor, within } from "storybook/test";
import preview from "#.storybook/preview";

import { LARGE_PEOPLE, PEOPLE, peopleOf, readyPeople } from "@/stories/activity-story-data";
import { withProvider, withStandardPage } from "@/stories/decorators";
import { recordScrollIntoView } from "@/stories/motion-preference";
import { settledPopup } from "@/stories/overlay";
import { expectNoPageOverflow } from "@/stories/reflow";
import { Stateful } from "@/stories/stateful";

import { ActivityPeopleTable, type ActivityPeopleTableProps } from "./ActivityPeopleTable";
import { personLevelLink } from "./people-links";

const meta = preview.meta({
	component: ActivityPeopleTable,
	decorators: [withStandardPage],
	args: {
		state: readyPeople(peopleOf(PEOPLE)),
		providerType: "GITHUB",
		audience: "members",
		order: { sort: "last-work", desc: true },
		onOrderChange: fn(),
		repo: [],
		personLink: personLevelLink,
		removedFocusId: "activity-heading",
	},
	render: (args) => (
		<Stateful initial={args.order}>
			{(order, setOrder) => (
				<ActivityPeopleTable
					{...args}
					order={order}
					onOrderChange={(next) => {
						args.onOrderChange(next);
						setOrder(next);
					}}
				/>
			)}
		</Stateful>
	),
});

/** The names, in the order the table shows them. */
function names(table: HTMLElement): (string | undefined)[] {
	return within(table)
		.getAllByRole("row")
		.slice(1)
		.map((row) => within(row).getAllByRole("link")[0]?.textContent);
}

/** The cell of a row under the column with this name. */
function cellUnder(table: HTMLElement, column: RegExp, row: HTMLElement): HTMLElement {
	const header = within(table).getByRole("columnheader", { name: column });
	const cell =
		within(row).getAllByRole("cell")[within(table).getAllByRole("columnheader").indexOf(header)];
	if (cell === undefined) {
		throw new Error(`The row has no cell under ${String(column)}`);
	}
	return cell;
}

/** For members: who worked last comes first, with what they worked on. No row has a position. */
export const Default = meta.story({
	play: async ({ canvas }) => {
		const table = canvas.getByRole("table", { name: "People" });
		await expect(names(table)).toStrictEqual([
			"Bob Brenner",
			"Ada Lovelace",
			"Chen Wei",
			"Dana Okafor",
			"Élodie Brière",
		]);
		await expect(within(table).getByRole("columnheader", { name: "Last work" })).toHaveAttribute(
			"aria-sort",
			"descending",
		);
		await expect(within(table).queryByRole("columnheader", { name: "Weekly trend" })).toBeNull();
		await expect(within(table).queryByRole("columnheader", { name: "Position" })).toBeNull();
		// Figures read right-aligned, a cell with nothing in it is one dash read as "None", and a
		// first contribution in the range is marked new.
		const chen = within(table).getByRole("row", { name: /Chen Wei/u });
		await expect(within(table).queryByRole("columnheader", { name: /contributions/iu })).toBeNull();
		await expect(cellUnder(table, /^Pull requests/u, chen).textContent).toBe("—None");
		await expect(within(chen).queryByText("New")).not.toBeInTheDocument();
		const elodie = within(table).getByRole("row", { name: /Élodie Brière/u });
		await expect(
			within(elodie).getByRole("img", { name: "First contribution in this range" }),
		).toBeVisible();
	},
});

/** The public page names no work in its list: the counts, the weeks and the trend. */
export const PublicPage = meta.story({
	args: { audience: "public", order: { sort: "contributions", desc: true } },
	play: async ({ canvas }) => {
		const table = canvas.getByRole("table", { name: "People" });
		await expect(within(table).queryByRole("columnheader", { name: "Last work" })).toBeNull();
		await expect(within(table).queryByRole("columnheader", { name: "Position" })).toBeNull();
		await expect(within(table).getByRole("columnheader", { name: "Active weeks" })).toBeVisible();
		const trend = within(table).getByRole("columnheader", { name: "Weekly trend" });
		await expect(within(trend).getByText("Trend")).toBeVisible();
	},
});

/** Bob and Dana have the same number of contributions, and stay in name order in both directions. */
export const EqualValuesByName = meta.story({
	args: { audience: "public", order: { sort: "contributions", desc: true } },
	play: async ({ canvas, userEvent }) => {
		const table = canvas.getByRole("table", { name: "People" });
		await expect(names(table)).toStrictEqual([
			"Ada Lovelace",
			"Bob Brenner",
			"Dana Okafor",
			"Chen Wei",
			"Élodie Brière",
		]);
		await userEvent.click(canvas.getByRole("button", { name: /^Contributions/u }));
		await expect(names(table)).toStrictEqual([
			"Élodie Brière",
			"Chen Wei",
			"Bob Brenner",
			"Dana Okafor",
			"Ada Lovelace",
		]);
	},
});

/** A person without a last work is not the one who worked longest ago: they stay at the end. */
export const NoLastWork = meta.story({
	args: {
		state: readyPeople(
			peopleOf(
				PEOPLE.map((entry) =>
					entry.person.login === "bob" ? { ...entry, lastWork: undefined } : entry,
				),
			),
		),
	},
	play: async ({ canvas, userEvent }) => {
		const table = canvas.getByRole("table", { name: "People" });
		await expect(names(table).at(-1)).toBe("Bob Brenner");
		await userEvent.click(canvas.getByRole("button", { name: "Last work" }));
		await expect(names(table)).toStrictEqual([
			"Élodie Brière",
			"Dana Okafor",
			"Chen Wei",
			"Ada Lovelace",
			"Bob Brenner",
		]);
		const bob = within(table).getByRole("row", { name: /Bob Brenner/u });
		await expect(cellUnder(table, /^Last work/u, bob).textContent).toBe("—None");
	},
});

/** In a row, every icon is reachable by the pointer and says what it counts. */
export const ChipTooltips = meta.story({
	play: async ({ canvas, userEvent }) => {
		const ada = within(canvas.getByRole("table", { name: "People" })).getByRole("row", {
			name: /Ada Lovelace/u,
		});
		for (const part of within(ada).getAllByRole("img")) {
			// What a pointer at the part's centre hits: the part, not the row's stretched link over it.
			const box = part.getBoundingClientRect();
			const hit = document.elementFromPoint(box.left + box.width / 2, box.top + box.height / 2);
			await expect(part.contains(hit)).toBe(true);
		}
		const helped = within(ada).getByRole("img", { name: /^Reviewed the work of \d+ people$/u });
		await userEvent.hover(helped);
		await expect(await settledPopup()).toHaveTextContent(/^Reviewed the work of \d+ people$/u);
	},
});

export const CountsDoNotOrderPeople = meta.story({
	play: async ({ args, canvas, userEvent }) => {
		const table = canvas.getByRole("table", { name: "People" });
		await expect(
			within(table).queryByRole("button", { name: /^(?:Code reviews|Pull requests|Issues)/u }),
		).not.toBeInTheDocument();
		await expect(
			within(table).queryByRole("columnheader", { name: "Contributions" }),
		).not.toBeInTheDocument();
		await userEvent.click(canvas.getByRole("button", { name: "Person" }));
		await expect(args.onOrderChange).toHaveBeenLastCalledWith({ sort: "name", desc: false });
	},
});

/** A first name sort runs A to Z even when a search currently leaves no rows. */
export const NameAfterNoMatches = meta.story({
	parameters: { chromatic: { viewports: [320] } },
	globals: { viewport: { value: "reflow" } },
	play: async ({ canvas, userEvent }) => {
		const search = canvas.getByRole("searchbox", { name: "Search people" });
		await userEvent.type(search, "zz");
		await expect(window.innerWidth).toBe(320);
		const table = canvas.getByRole("table", { name: "People" });
		const container = table.closest<HTMLElement>("[data-slot='table-container']");
		if (!container) {
			throw new Error("The table has no scroll container");
		}
		const title = canvas.getByText("No one matches your search");
		await expect(title).toBeVisible();
		for (const scrollLeft of [0, container.scrollWidth]) {
			container.scrollLeft = scrollLeft;
			const box = title.getBoundingClientRect();
			await expect(box.width).toBeGreaterThan(0);
			await expect(box.left).toBeGreaterThanOrEqual(0);
			await expect(box.right).toBeLessThanOrEqual(window.innerWidth);
		}
		await expect(container.scrollLeft).toBeGreaterThan(0);
		container.scrollLeft = 0;
		await expectNoPageOverflow();
		await userEvent.click(canvas.getByRole("button", { name: "Person" }));
		await expect(canvas.getByRole("columnheader", { name: "Person" })).toHaveAttribute(
			"aria-sort",
			"ascending",
		);
		await userEvent.clear(search);
		await expect(canvas.queryByText("No one matches your search")).not.toBeInTheDocument();
		await expect(names(table)).toStrictEqual([
			"Ada Lovelace",
			"Bob Brenner",
			"Chen Wei",
			"Dana Okafor",
			"Élodie Brière",
		]);
		await userEvent.click(canvas.getByRole("button", { name: "Person" }));
		await expect(canvas.getByRole("columnheader", { name: "Person" })).toHaveAttribute(
			"aria-sort",
			"descending",
		);
		await expect(names(table)).toStrictEqual([
			"Élodie Brière",
			"Dana Okafor",
			"Chen Wei",
			"Bob Brenner",
			"Ada Lovelace",
		]);
	},
});

/** A search folds case and accents. */
export const Search = meta.story({
	play: async ({ canvas, userEvent }) => {
		await userEvent.type(canvas.getByRole("searchbox", { name: "Search people" }), "elodie");
		await expect(names(canvas.getByRole("table", { name: "People" }))).toStrictEqual([
			"Élodie Brière",
		]);
		await expect(canvas.getByText("1 of 5 people")).toBeVisible();
	},
});

export const Empty = meta.story({
	args: { state: readyPeople(peopleOf([])) },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("No project activity in this range")).toBeVisible();
	},
});

/** With repositories picked, the empty table names its scope. */
export const EmptyForRepositories = meta.story({
	args: { state: readyPeople(peopleOf([])), repo: ["hephaestus-build/Hephaestus"] },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("No activity in these repositories in this range")).toBeVisible();
	},
});

/** The previous range's figures stand in drained of their state colours, never as the new range's. */
export const Stale = meta.story({
	args: { state: { status: "ready", people: peopleOf(PEOPLE), stale: true } },
	play: async ({ canvas }) => {
		const table = canvas.getByRole("table", { name: "People" });
		await expect(table).toHaveAttribute("aria-busy", "true");
		await expect(getComputedStyle(table).filter).toContain("grayscale");
	},
});

/** An empty result that stands in while the next range loads is marked as the previous one's. */
export const StaleEmpty = meta.story({
	args: { state: { status: "ready", people: peopleOf([]), stale: true } },
	play: async ({ canvas }) => {
		await expect(
			canvas.getByText("No project activity in this range").closest("[aria-busy='true']"),
		).not.toBeNull();
	},
});

export const Loading = meta.story({
	args: { state: { status: "loading" } },
	play: async ({ canvas }) => {
		const table = canvas.getByRole("table", { name: "People" });
		await expect(table).toHaveAttribute("aria-busy", "true");
		await expect(canvas.queryAllByRole("link")).toHaveLength(0);
	},
});

const onRetry = fn();

export const Failed = meta.story({
	args: { state: { status: "error", pending: false, error: new Error("Network down"), onRetry } },
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: /Retry/u }));
		await expect(onRetry).toHaveBeenCalledOnce();
	},
});

/** While a failed refresh is tried again, the warning stays, its Retry is busy and the people stay. */
export const RefreshRetrying = meta.story({
	args: {
		state: {
			status: "ready",
			people: peopleOf(PEOPLE),
			stale: false,
			refreshFailure: { error: { status: 503 }, pending: true, onRetry: fn() },
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("button", { name: "Retrying…" })).toHaveAttribute(
			"aria-disabled",
			"true",
		);
		await expect(canvas.getByRole("alert")).toHaveTextContent("Couldn’t refresh people");
		const table = canvas.getByRole("table", { name: "People" });
		await expect(names(table)).toHaveLength(PEOPLE.length);
	},
});

const onRetryRefresh = fn();

/** A range that was read as empty stays empty when its refresh fails, with the warning above it. */
export const RefreshFailedEmpty = meta.story({
	args: {
		state: {
			status: "ready",
			people: peopleOf([]),
			stale: false,
			refreshFailure: { error: { status: 503 }, pending: false, onRetry: onRetryRefresh },
		},
	},
	play: async ({ canvas, userEvent }) => {
		await expect(canvas.getByRole("alert")).toHaveTextContent("Couldn’t refresh people");
		await expect(canvas.getByText("No project activity in this range")).toBeVisible();
		await userEvent.click(canvas.getByRole("button", { name: "Retry" }));
		await expect(onRetryRefresh).toHaveBeenCalledOnce();
	},
});

export const Dark = meta.story({ globals: { theme: "dark" } });

/** GitLab's own icons and colours: Pajamas merge requests, merged in blue. */
export const GitLab = meta.story({
	decorators: [withProvider("GITLAB")],
	args: { providerType: "GITLAB" },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("columnheader", { name: /Merge requests/u })).toBeVisible();
		await expect(canvas.getAllByRole("img", { name: /merged$/u }).length).toBeGreaterThan(0);
	},
});

export const GitLabDark = meta.story({
	decorators: [withProvider("GITLAB")],
	args: { providerType: "GITLAB" },
	globals: { theme: "dark" },
});

const LONG_NAME = "Maximiliane Alexandra Featherstonehaugh-Wolfeschlegelsteinhausen";
const TWO_WORD_NAME = "Konstantin Abernathy";
const large = peopleOf(LARGE_PEOPLE);
// LARGE_PEOPLE is in last-work order, so both names appear on the first page.
const [longFirst, twoWordSecond] = large.people;

/** Four-digit pairs in both two-part columns. */
const BUSY = {
	pullRequestsOpened: 1234,
	pullRequestsMerged: 1187,
	pullRequestsReviewed: 2048,
	peopleHelped: 1024,
	issuesOpened: 3,
};

function renamed(row: (typeof large.people)[number]) {
	if (row === longFirst) {
		return {
			...row,
			person: { ...row.person, name: LONG_NAME },
			counts: {
				...row.counts,
				...BUSY,
				contributions: BUSY.pullRequestsOpened + BUSY.pullRequestsReviewed + BUSY.issuesOpened,
			},
		};
	}
	if (row === twoWordSecond) {
		return { ...row, person: { ...row.person, name: TWO_WORD_NAME } };
	}
	return row;
}

const busyPeople = {
	...large,
	people: large.people.map(renamed),
	highlights: {
		...large.highlights,
		firstContributors: longFirst ? [longFirst.person.id] : [],
	},
};

/** The same widths as the large table, from its first rows: the narrow layout reads one row at a time. */
const fewBusyPeople = {
	...busyPeople,
	people: busyPeople.people.slice(0, 8),
};

/** 250 people render 50 at a time; at full width a four-digit pair sits side by side. */
export const Large = meta.story({
	args: { state: readyPeople(busyPeople), order: { sort: "last-work", desc: true } },
	play: async ({ canvas, userEvent }) => {
		const table = canvas.getByRole("table", { name: "People" });
		const bodyRows = () => table.querySelectorAll("tbody tr");
		await expect(bodyRows()).toHaveLength(50);
		await expect(canvas.getByText("250 people")).toBeVisible();
		const head = within(table).getAllByRole("columnheader");
		const pullRequests = head.findIndex((header) => header.textContent.includes("Pull requests"));
		const longRow = within(table).getByText(LONG_NAME).closest("tr");
		const cell = longRow?.cells[pullRequests];
		const [opened, merged] = cell ? within(cell).getAllByRole("img") : [];
		if (!opened || !merged) {
			throw new Error("The pull request figures are not both shown");
		}
		await expect(merged.getBoundingClientRect().left).toBeGreaterThanOrEqual(
			opened.getBoundingClientRect().right,
		);
		await expect(
			Math.abs(merged.getBoundingClientRect().top - opened.getBoundingClientRect().top),
		).toBeLessThanOrEqual(1);
		await userEvent.click(canvas.getByRole("button", { name: "Show more people" }));
		await expect(bodyRows()).toHaveLength(100);
	},
});

/**
 * Below `sm`: the name pinned at the edge, stacked pairs, short headers that start
 * their full names, and the controls and figures whole beside the name.
 */
async function expectNarrowTable(
	{ args, canvas, userEvent }: StoryContext<ActivityPeopleTableProps>,
	expected: { width: number; region: number; pullRequests: RegExp },
) {
	await expect(window.innerWidth).toBe(expected.width);
	const table = canvas.getByRole("table", { name: "People" });
	const container = table.closest<HTMLElement>("[data-slot='table-container']");
	if (!container) {
		throw new Error("The table has no scroll container");
	}
	await expect(Math.round(container.getBoundingClientRect().width)).toBe(expected.region);
	const metrics = [
		...(args.audience === "members"
			? [/^Last work/u]
			: [/^Active weeks/u, /^Weekly trend/u, /^Total contributions/u]),
		expected.pullRequests,
		/^Code reviews/u,
		/^Issues/u,
	];

	const longRow = within(table).getByRole("row", { name: new RegExp(LONG_NAME, "u") });
	longRow.scrollIntoView({ block: "center" });
	const cells = within(longRow).getAllByRole("cell");
	const headers = within(table).getAllByRole("columnheader");
	const [nameCell] = cells;
	if (!nameCell) {
		throw new Error("The row has no name cell");
	}
	container.scrollLeft = 0;
	const innerLeft = container.getBoundingClientRect().left + container.clientLeft;
	const innerRight = innerLeft + container.clientWidth;
	await expect(Math.abs(nameCell.getBoundingClientRect().left - innerLeft)).toBeLessThanOrEqual(1);
	for (const metric of metrics) {
		const header = within(table).getByRole("columnheader", { name: metric });
		const cell = cells[headers.indexOf(header)];
		if (!cell) {
			throw new Error(`No figures under ${String(metric)}`);
		}
		const label = within(header).queryByRole("button") ?? header.firstElementChild;
		const chips = [...within(cell).queryAllByRole("img"), ...within(cell).queryAllByRole("link")];
		const figures = chips.length > 0 ? chips : [cell.firstElementChild];
		if (!label || figures.some((figure) => figure === null)) {
			throw new Error("A metric has no visible label or figures");
		}
		// A figure can start before its right-aligned label. Bring both past the pinned name.
		const parts = [label, ...figures].filter((part) => part !== null);
		const edge = nameCell.getBoundingClientRect().right;
		container.scrollLeft +=
			Math.min(...parts.map((part) => part.getBoundingClientRect().left)) - edge;
		for (const part of parts) {
			const box = part.getBoundingClientRect();
			await expect(box.left).toBeGreaterThanOrEqual(edge - 1);
			await expect(box.right).toBeLessThanOrEqual(innerRight + 1);
		}
		await expect(cell.scrollWidth).toBeLessThanOrEqual(cell.clientWidth + 1);
		// Each figure is what a pointer at it reaches, not the pinned name over it.
		for (const chip of within(cell).queryAllByRole("img")) {
			const box = chip.getBoundingClientRect();
			const hit = document.elementFromPoint(box.left + box.width / 2, box.top + box.height / 2);
			await expect(chip.contains(hit)).toBe(true);
		}
	}
	// Four-digit pairs stay whole and stack: merged under opened.
	const pullRequestsHeader = within(table).getByRole("columnheader", {
		name: expected.pullRequests,
	});
	const pullRequests = cells[headers.indexOf(pullRequestsHeader)];
	if (!pullRequests) {
		throw new Error("No pull request figures");
	}
	await expect(within(pullRequests).getByText("1,234")).toBeVisible();
	await expect(within(pullRequests).getByText("1,187")).toBeVisible();
	const [opened, merged] = within(pullRequests).getAllByRole("img");
	if (!opened || !merged) {
		throw new Error("The pull request figures are not both shown");
	}
	await expect(merged.getBoundingClientRect().top).toBeGreaterThanOrEqual(
		opened.getBoundingClientRect().bottom - 1,
	);

	await expectKeyboardSortReveal({ args, canvas, userEvent }, expected.pullRequests);

	// The keyboard reaches the full name through the sort buttons, and it is not covered.
	const link = within(longRow).getByRole("link", { name: LONG_NAME });
	canvas.getByRole("searchbox", { name: "Search people" }).focus();
	for (let step = 0; step < 12 && document.activeElement !== link; step += 1) {
		await userEvent.tab();
	}
	await expect(link).toHaveFocus();
	const linkBox = link.getBoundingClientRect();
	const hit = document.elementFromPoint(
		linkBox.left + linkBox.width / 2,
		linkBox.top + linkBox.height / 2,
	);
	await expect(link.contains(hit)).toBe(true);
	if (args.audience === "members") {
		await expect(within(pullRequestsHeader).queryByRole("button")).toBeNull();
		const lastWork = within(table).getByRole("columnheader", { name: /^Last work/u });
		within(lastWork).getByRole("button").focus();
		await userEvent.keyboard("{Enter}");
		await expect(lastWork).toHaveAttribute("aria-sort", "ascending");
	} else {
		within(pullRequestsHeader).getByRole("button").focus();
		await userEvent.keyboard("{Enter}");
		await expect(pullRequestsHeader).toHaveAttribute("aria-sort", "descending");
	}
	await expectNoPageOverflow();

	const lineHeight = Number.parseFloat(getComputedStyle(link).lineHeight);
	await expect(link.clientHeight).toBeLessThanOrEqual(2 * lineHeight + 1);
	await expect(link.clientHeight).toBeGreaterThan(lineHeight + 1);
	await expect(link.scrollHeight).toBeGreaterThan(link.clientHeight);
	const twoWord = within(table).getByRole("link", { name: TWO_WORD_NAME });
	await expect(twoWord.clientHeight).toBeGreaterThan(lineHeight + 1);
	await expect(twoWord.scrollHeight).toBeLessThanOrEqual(twoWord.clientHeight + 1);
	await expect(
		within(longRow).getByRole("img", { name: "First contribution in this range" }),
	).toBeVisible();
}

async function expectKeyboardSortReveal(
	{
		args,
		canvas,
		userEvent,
	}: Pick<StoryContext<ActivityPeopleTableProps>, "args" | "canvas" | "userEvent">,
	pullRequests: RegExp,
) {
	const table = canvas.getByRole("table", { name: "People" });
	const container = table.closest<HTMLElement>("[data-slot='table-container']");
	if (!container) {
		throw new Error("The table has no scroll container");
	}
	const innerRight =
		container.getBoundingClientRect().left + container.clientLeft + container.clientWidth;
	// Partly panned, so the target is under the pinned name, and panned to the end, so it is past it:
	// either way the keyboard brings a sort button out from under the name.
	const personHeader = within(table).getByRole("columnheader", { name: "Person" });
	const sortButton = (name: RegExp) => within(table).getByRole("button", { name });
	const moves = [
		[
			/^Person/u,
			args.audience === "members" ? /^Last work/u : /^(?:Total )?contributions/iu,
			false,
		],
		...(args.audience === "public" ? [[/^Code reviews/u, pullRequests, true] as const] : []),
	] as const;
	for (const [offset, [from, to, shift]] of [125, container.scrollWidth].flatMap((pan) =>
		moves.map((move) => [pan, move] as const),
	)) {
		sortButton(from).focus({ preventScroll: true });
		container.scrollLeft = offset;
		await userEvent.tab({ shift });
		const target = sortButton(to);
		await expect(target).toHaveFocus();
		const box = target.getBoundingClientRect();
		await expect(box.left).toBeGreaterThanOrEqual(personHeader.getBoundingClientRect().right - 1);
		await expect(box.right).toBeLessThanOrEqual(innerRight + 1);
		const covering = document.elementFromPoint(box.left + box.width / 2, box.top + box.height / 2);
		await expect(target.contains(covering)).toBe(true);
	}
}

/** The page's own table region at 320px. */
export const NarrowScroll = meta.story({
	parameters: {
		layout: "fullscreen",
		chromatic: { viewports: [320] },
	},
	globals: { viewport: { value: "reflow" } },
	args: { state: readyPeople(fewBusyPeople), order: { sort: "last-work", desc: true } },
	play: async (context) => {
		await expectNarrowTable(context, {
			width: 320,
			region: 288,
			pullRequests: /^PRs \(Pull requests\)/u,
		});
	},
});

/** The public page's columns at 320px. */
export const NarrowScrollPublic = meta.story({
	...NarrowScroll.input,
	args: {
		...NarrowScroll.input.args,
		audience: "public",
		order: { sort: "contributions", desc: true },
	},
});

/** GitLab's short column header at 320px, which starts its full name. */
export const NarrowGitLab = meta.story({
	decorators: [withProvider("GITLAB")],
	args: { providerType: "GITLAB" },
	parameters: { chromatic: { viewports: [320] } },
	globals: { viewport: { value: "reflow" } },
	play: async ({ canvas }) => {
		await expect(
			canvas.getByRole("columnheader", { name: /^MRs \(Merge requests\)/u }),
		).toBeVisible();
		await expectNoPageOverflow();
	},
});

export const LoadingNarrow = meta.story({
	...Loading.input,
	parameters: {
		layout: "fullscreen",
		chromatic: { viewports: [320] },
	},
	globals: { viewport: { value: "reflow" } },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("table", { name: "People" })).toHaveAttribute(
			"aria-busy",
			"true",
		);
		await expect(canvas.getByRole("columnheader", { name: /^Last work/u })).toBeVisible();
		await expect(canvas.queryAllByRole("link")).toHaveLength(0);
		await expectNoPageOverflow();
	},
});

const sortScroll = recordScrollIntoView();

async function expectInstantSortReveal({
	args,
	canvas,
	userEvent,
}: StoryContext<ActivityPeopleTableProps>) {
	await expectKeyboardSortReveal({ args, canvas, userEvent }, /^Pull requests/u);
	const sort = canvas.getByRole("button", { name: /^Last work/u });
	await expect(sortScroll.behaviorsFor(sort)).toEqual(["instant", "instant"]);
	await waitFor(async () => {
		await expect(sort).toHaveFocus();
	});
}

export const KeyboardFocusWide = meta.story({
	parameters: {
		layout: "fullscreen",
		viewport: {
			options: {
				narrowDesktop: { name: "Narrow desktop", styles: { width: "700px", height: "900px" } },
			},
		},
	},
	globals: { viewport: { value: "narrowDesktop" } },
	args: { state: readyPeople(fewBusyPeople), order: { sort: "last-work", desc: true } },
	beforeEach: sortScroll.beforeEach(false),
	play: async (context) => {
		await expect(window.innerWidth).toBe(700);
		await expectInstantSortReveal(context);
		await context.userEvent.click(context.canvas.getByRole("button", { name: "Person" }));
		await expectKeyboardSortReveal(context, /^Pull requests/u);
		await expectNoPageOverflow();
	},
});

export const KeyboardFocusWideSparse = meta.story({
	parameters: {
		layout: "fullscreen",
		viewport: {
			options: {
				narrowDesktop: { name: "Narrow desktop", styles: { width: "700px", height: "900px" } },
			},
		},
	},
	globals: { viewport: { value: "narrowDesktop" } },
	args: { state: readyPeople(peopleOf(PEOPLE)) },
	play: async (context) => {
		await expect(window.innerWidth).toBe(700);
		await expectKeyboardSortReveal(context, /^Pull requests/u);
		await context.userEvent.click(context.canvas.getByRole("button", { name: "Person" }));
		await expectKeyboardSortReveal(context, /^Pull requests/u);
		await expectNoPageOverflow();
	},
});
