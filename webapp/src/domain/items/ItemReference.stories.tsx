import { expect, fn, screen, spyOn, waitFor, within } from "storybook/test";
import preview from "#.storybook/preview";
import { TextLevel } from "@/lib/text-level";
import { expectSettledVisible, settledPopup } from "@/stories/overlay";
import { expectNoPageOverflow, expectWithinViewport } from "@/stories/reflow";
import { minutesBefore } from "@/stories/story-clock";
import { ItemReference, ItemScope } from "./ItemReference";
import { articleRef, facts, merge, mirror, pull, sam, unavailable } from "./token-fixtures";

/** The preview loads its code when it opens. */
const LOADED = { timeout: 3000 };

const meta = preview.meta({
	component: ItemReference,
	parameters: { layout: "padded" },
	args: { to: pull },
	render: (args) => (
		<p className="mx-auto max-w-lg text-sm">
			<ItemReference {...args} />
		</p>
	),
});

/** Pause on a link with Tab to see the same preview that a pointer opens. */
export const Default = meta.story({
	play: async ({ canvas, userEvent }) => {
		const link = canvas.getByRole("link", {
			name: /^web#18 .*Pull request .*Save the last stop .*Merged .*opens in a new tab/u,
		});
		await expect(link).toHaveAttribute("href", pull.url);
		await userEvent.tab();
		const panel = await settledPopup();
		await expect(panel.closest("p")).toBeNull();
		await expectWithinViewport(panel);
		await expect(
			await within(panel).findByRole("button", { name: "Copy atlas/web#18" }, LOADED),
		).toBeEnabled();
		await userEvent.keyboard("{Escape}");
		await waitFor(async () => expect(link).not.toHaveAttribute("data-open"));
		await expect(link).toHaveFocus();
	},
});

/** The visible name and login identify the link when the person has no photo. */
export const PersonWithoutPhoto = meta.story({
	args: {
		to: { ...sam, nativeLabel: "sam-west", url: "https://code.example.org/sam-west" },
		level: "named",
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("SA")).toBeVisible();
		await expect(canvas.getByRole("link")).toHaveAccessibleName(/^Sam sam-west .*GitLab/u);
	},
});

export const QuietPerson = meta.story({
	args: { ...PersonWithoutPhoto.input.args, quiet: true },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("SA")).toHaveStyle({ width: "24px", height: "24px" });
		await expect(canvas.getByRole("link")).toHaveAccessibleName(/^Sam sam-west .*GitLab/u);
	},
});

export const QuietPlaces = meta.story({
	render: () => (
		<ItemScope items={[merge.place, mirror.place]}>
			<div className="grid gap-3 text-sm">
				<ItemReference
					to={{
						...merge.place,
						title: "web",
						nativeLabel: undefined,
						path: "atlas/web",
						url: "https://code.example.org/atlas/web",
					}}
					level="named"
					quiet
					textOnly
				/>
				<ItemReference
					to={{ ...mirror.place, title: "web", nativeLabel: undefined, path: "atlas/web" }}
					level="named"
					quiet
					textOnly
				/>
			</div>
		</ItemScope>
	),
	play: async ({ canvas, userEvent }) => {
		const link = canvas.getByRole("link", { name: /code\.example\.org/u });
		const button = canvas.getByRole("button", { name: /research\.example\.org/u });
		for (const trigger of [link, button]) {
			await expect(within(trigger).getByText("atlas/web")).toBeVisible();
			await expect(trigger).not.toHaveTextContent(/GitLab|example\.org/u);
			await expect(within(trigger).queryByRole("img", { hidden: true })).toBeNull();
			await expect(getComputedStyle(trigger).textDecorationLine).toBe("none");
			await userEvent.tab();
			await expect(trigger).toHaveFocus();
			await expect(getComputedStyle(trigger).textDecorationLine).toBe("underline");
		}
		await userEvent.keyboard("{Enter}");
		await expectSettledVisible(await screen.findByRole("dialog"));
		await userEvent.keyboard("{Escape}");
	},
});

export const Mark = meta.story({
	args: { to: merge, level: "mark", onOpen: fn() },
	play: async ({ args, canvas, userEvent }) => {
		const trigger = canvas.getByRole("button", { name: /Keep the route .*Merge request .*Open/u });
		await userEvent.click(trigger);
		const popup = await screen.findByRole("dialog", { name: /Keep the route/u });
		await expectSettledVisible(popup);
		const panel = within(popup);
		await expect(
			await panel.findByRole("link", { name: /Open in GitLab/u }, LOADED),
		).toHaveAttribute("href", merge.url);
		await userEvent.click(panel.getByRole("button", { name: "Open here" }));
		await expect(args.onOpen).toHaveBeenCalledWith(merge);
	},
});

export const Cell = meta.story({
	render: (args) => (
		<TextLevel value="cell">
			<ItemReference {...args} />
		</TextLevel>
	),
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("link")).toHaveAccessibleName(/^#18 · Pull request/u);
	},
});

export const Title = meta.story({
	render: (args) => (
		<TextLevel value="title">
			<h2 className="text-xl">
				<ItemReference {...args} />
			</h2>
		</TextLevel>
	),
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("link")).toHaveAccessibleName(/^Save the last stop #18/u);
	},
});

export const AcrossHosts = meta.story({
	args: { to: merge, level: "number" },
	render: (args) => (
		<ItemScope items={[merge, mirror]}>
			<div className="grid gap-3 text-sm">
				<ItemReference {...args} />
				<ItemReference to={mirror} level="number" />
			</div>
		</ItemScope>
	),
	play: async ({ canvas, userEvent }) => {
		const first = canvas.getByRole("link", { name: /^atlas\/web!18 · code\.example\.org/u });
		const second = canvas.getByRole("link", { name: /^atlas\/web!18 · research\.example\.org/u });
		await expect(first).toHaveAttribute("href", merge.url);
		await expect(second).toHaveAttribute("href", mirror.url);
		await userEvent.hover(second);
		const popup = await settledPopup();
		await expect(
			await within(popup).findByRole("link", { name: /Open in GitLab/u }, LOADED),
		).toHaveAttribute("href", mirror.url);
	},
});

export const Rich = meta.story({
	args: { level: "rich", facts: { ...facts, at: minutesBefore(23) } },
});

export const NarrowAndRightToLeft = meta.story({
	globals: { viewport: { value: "reflow" } },
	args: {
		level: "rich",
		facts: { ...facts, at: minutesBefore(23) },
		to: {
			...pull,
			title: "خريطة الطريق من القرية إلى الينبوع",
			place: {
				...pull.place,
				nativeLabel: "atlas/long-distance-walking-routes-without-a-network-connection",
			},
		},
	},
	render: (args) => (
		<div dir="rtl">
			<ItemReference {...args} />
		</div>
	),
	play: async () => expectNoPageOverflow(),
});

export const NativePreview = meta.story({
	args: { level: "preview", facts },
	play: async ({ canvas, userEvent }) => {
		const write = spyOn(navigator.clipboard, "writeText").mockResolvedValue(undefined);
		try {
			await userEvent.click(
				await canvas.findByRole("button", { name: "Copy atlas/web#18" }, LOADED),
			);
			await expect(write).toHaveBeenCalledWith("atlas/web#18");
		} finally {
			write.mockRestore();
		}
	},
});
export const Evidence = meta.story({ args: { level: "evidence", facts } });
export const NewToolAndState = meta.story({ args: { to: articleRef, level: "rich" } });
export const Moved = meta.story({
	args: {
		to: {
			...merge,
			traits: [
				{ code: "MOVED", name: "Moved" },
				{ code: "RENAMED", name: "Renamed" },
			],
		},
		level: "placed",
	},
});
export const Disconnected = meta.story({
	args: {
		to: { ...merge, traits: [{ code: "DISCONNECTED", name: "Disconnected" }] },
		level: "named",
	},
});
export const Removed = meta.story({
	args: { to: { ...pull, availability: "REMOVED" }, level: "rich" },
});

export const Loading = meta.story({ args: { to: "loading" } });
export const NoAccess = meta.story({ args: { to: unavailable } });
export const NoLiveLink = meta.story({
	args: { to: { ...merge, url: undefined }, level: "short" },
	play: async ({ canvas, userEvent }) => {
		const trigger = canvas.getByRole("button", { name: /^web!18/u });
		await userEvent.tab();
		await userEvent.keyboard("{Enter}");
		const panel = await screen.findByRole("dialog");
		await expect(panel.closest("p")).toBeNull();
		await expectSettledVisible(panel);
		// The card is there with its copy button, and it has no link.
		await within(panel).findByRole("button", { name: /^Copy /u }, LOADED);
		await expect(within(panel).queryByRole("link")).toBeNull();
		await userEvent.keyboard("{Escape}");
		await waitFor(async () => expect(trigger).toHaveFocus());
	},
});
