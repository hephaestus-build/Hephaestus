import { expect, fn, userEvent, waitFor } from "storybook/test";
import preview from "#.storybook/preview";

import { Stateful } from "@/stories/stateful";

import { EntryVersionList } from "./EntryVersionList";
import { entryVersionTexts, entryVersions } from "./manage-examples";
import { firstText } from "./what-helps";

const meta = preview.meta({
	component: EntryVersionList,
	parameters: { layout: "padded" },
	args: {
		state: { status: "ready", versions: entryVersions },
		reading: null,
		onRead: fn(),
		onCloseReading: fn(),
		pendingNumber: null,
		disabled: false,
		onUse: fn(),
	},
});

/** The version in use offers no action. Each earlier one can be used again. */
export const Default = meta.story({
	play: async ({ args, canvas }) => {
		const rows = canvas.getAllByRole("listitem");
		await expect(rows).toHaveLength(3);
		await expect(rows[0]).toHaveTextContent(/Version 3.*In use.*Published .* by Ada Lovelace/u);
		await expect(rows[1]).toHaveTextContent(/Version 2.*From the catalog, /u);
		await expect(canvas.queryByRole("button", { name: "Use this version 3" })).toBeNull();

		await userEvent.click(canvas.getByRole("button", { name: "Use this version 2" }));
		await expect(args.onUse).toHaveBeenCalledWith(entryVersions[1]);
	},
});

/**
 * The version that an admin uses is in use at once, and its button goes. The heading of the list
 * takes the focus that the button had.
 */
export const UseAnEarlierVersion = meta.story({
	render: (args) => (
		<Stateful initial={3}>
			{(inUse, use) => (
				<EntryVersionList
					{...args}
					state={{
						status: "ready",
						versions: entryVersions.map((version) => ({
							...version,
							current: version.number === inUse,
						})),
					}}
					onUse={(version) => {
						args.onUse(version);
						use(version.number);
					}}
				/>
			)}
		</Stateful>
	),
	play: async ({ canvas }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Use this version 2" }));

		await expect(canvas.queryByRole("button", { name: "Use this version 2" })).toBeNull();
		await expect(canvas.getByRole("button", { name: "Use this version 3" })).toBeVisible();
		await waitFor(async () => {
			await expect(canvas.getByRole("heading", { name: "Versions" })).toHaveFocus();
		});
	},
});

const textOf = (number: number) => {
	const version = entryVersionTexts.find((text) => text.number === number);
	return version === undefined
		? ({ status: "loading" } as const)
		: ({ status: "ready", version } as const);
};

/**
 * An admin reads an earlier text before bringing it back. The list has each name and summary, and
 * the page of a version is read when it opens. One text is open at a time.
 */
export const ReadAnEarlierText = meta.story({
	render: (args) => (
		<Stateful initial={null as number | null}>
			{(number, read) => (
				<EntryVersionList
					{...args}
					reading={number === null ? null : { number, text: textOf(number) }}
					onRead={(opened) => {
						args.onRead(opened);
						read(opened);
					}}
					onCloseReading={() => read(null)}
				/>
			)}
		</Stateful>
	),
	play: async ({ args, canvas }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Text of version 1" }));
		await expect(args.onRead).toHaveBeenCalledWith(1);
		await expect(await canvas.findByText("Keep commits small")).toBeVisible();
		await expect(canvas.getByRole("heading", { level: 3, name: "How to do it" })).toBeVisible();

		await userEvent.click(canvas.getByRole("button", { name: "Text of version 3" }));
		await waitFor(async () => {
			await expect(canvas.queryByText("Keep commits small")).toBeNull();
		});
		await expect(canvas.getByRole("button", { name: "Text of version 3" })).toHaveAttribute(
			"aria-expanded",
			"true",
		);
	},
});

/** The name and the summary come from the list, so they show while the page is on its way. */
export const TextLoading = meta.story({
	args: { reading: { number: 2, text: { status: "loading" } } },
	play: async ({ canvas }) => {
		await expect(
			await canvas.findByRole("region", { name: "Loading the page of version 2" }),
		).toBeVisible();
		await expect(canvas.getByText("Each commit does one thing.")).toBeVisible();
	},
});

export const TextLoadError = meta.story({
	args: {
		reading: {
			number: 2,
			text: { status: "error", error: { status: 500 }, pending: false, onRetry: fn() },
		},
	},
	play: async ({ args, canvas }) => {
		await expect(await canvas.findByText("We could not load the page of version 2")).toBeVisible();
		await userEvent.click(canvas.getByRole("button", { name: "Retry" }));
		await expect(
			args.reading?.text.status === "error" && args.reading.text.onRetry,
		).toHaveBeenCalledOnce();
	},
});

/** A competency can have a name and a summary only. */
export const TextWithoutAPage = meta.story({
	args: {
		reading: {
			number: 2,
			text: {
				status: "ready",
				version: {
					...firstText("COMPETENCY", "Working together"),
					number: 2,
					placeHidden: false,
				},
			},
		},
	},
	play: async ({ canvas }) => {
		await expect(await canvas.findByText("This version has no page.")).toBeVisible();
	},
});

/** A version whose words are on the web says where, and does not miss a page. */
export const WordsOnTheWeb = meta.story({
	args: {
		reading: {
			number: 2,
			text: {
				status: "ready",
				version: {
					...firstText("GUIDE", "How to stack changes"),
					number: 2,
					placeHidden: false,
					source: "WEB",
					webAddress: "https://example.com/stacking",
				},
			},
		},
	},
	play: async ({ canvas }) => {
		await expect(await canvas.findByText("https://example.com/stacking")).toBeVisible();
		await expect(canvas.queryByText("This version has no page.")).toBeNull();
	},
});

/** While one version is on its way, no other can start. */
export const Using = meta.story({
	args: { pendingNumber: 2 },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("button", { name: "Use this version 2" })).toHaveAttribute(
			"aria-busy",
			"true",
		);
		await expect(canvas.getByRole("button", { name: "Use this version 1" })).toBeDisabled();
	},
});

/** An entry that was never published has no version, so the section does not show. */
export const NeverPublished = meta.story({
	args: { state: { status: "ready", versions: [] } },
	play: async ({ canvas }) => {
		await expect(canvas.queryByRole("heading", { name: "Versions" })).toBeNull();
	},
});

export const Loading = meta.story({
	args: { state: { status: "loading" } },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("region", { name: "Loading versions" })).toBeVisible();
	},
});

export const LoadError = meta.story({
	args: {
		state: { status: "error", error: new Error("offline"), pending: false, onRetry: fn() },
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("alert")).toHaveTextContent("We could not load the versions");
	},
});
