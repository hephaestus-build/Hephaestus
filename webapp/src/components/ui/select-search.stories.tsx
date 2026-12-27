import { expect, screen, waitFor } from "storybook/test";
import preview from "#.storybook/preview";

import {
	Select,
	SelectContent,
	SelectItem,
	SelectTrigger,
	SelectValue,
} from "@/components/ui/select";
import {
	SelectClear,
	SelectEmpty,
	SelectInput,
	SelectList,
	SelectStatus,
} from "@/components/ui/select-search";
import { Stateful } from "@/stories/stateful";

type Language = "de" | "en" | "fr";

const LANGUAGES: readonly { value: Language; label: string }[] = [
	{ value: "de", label: "Deutsch" },
	{ value: "en", label: "English" },
	{ value: "fr", label: "Français" },
];

/** A searchable select of several languages, with Clear beside its trigger. */
const meta = preview.meta({
	component: SelectInput,
	subcomponents: { SelectList, SelectEmpty, SelectClear, SelectStatus },
	parameters: { layout: "padded" },
	tags: ["autodocs"],
	args: { "aria-label": "Search languages", placeholder: "Search…" },
	render: (args) => (
		<Stateful<Language[]> initial={["de"]}>
			{(value, setValue) => (
				<Select items={LANGUAGES} multiple value={value} onValueChange={setValue}>
					<div className="flex items-center gap-0.5">
						<SelectTrigger aria-label="Languages">
							{value.length === 0 ? "Languages" : `Languages: ${value.length}`}
						</SelectTrigger>
						<SelectClear aria-label="Clear languages" />
					</div>
					<SelectContent aria-label="Languages">
						<SelectInput {...args} />
						<SelectEmpty>No matches.</SelectEmpty>
						<SelectList aria-label="Language options">
							{LANGUAGES.map((language) => (
								<SelectItem key={language.value} value={language.value}>
									{language.label}
								</SelectItem>
							))}
						</SelectList>
					</SelectContent>
				</Select>
			)}
		</Stateful>
	),
});

/** Opening focuses the field; typing filters, ignoring accents; a choice keeps the list open. */
export const Default = meta.story({
	play: async ({ canvas, userEvent }) => {
		const trigger = canvas.getByRole("combobox", { name: "Languages" });
		await userEvent.click(trigger);
		const search = await screen.findByRole("combobox", { name: "Search languages" });
		await waitFor(async () => expect(search).toHaveFocus());
		await userEvent.keyboard("franc");
		await expect(screen.getAllByRole("option").map((option) => option.textContent)).toEqual([
			"Français",
		]);
		await userEvent.keyboard("{Enter}");
		await expect(screen.getByRole("listbox", { name: "Language options" })).toBeVisible();
		await expect(trigger).toHaveTextContent("Languages: 2");
	},
});

/** A search that matches nothing shows the empty message in place of the options. */
export const NoMatches = meta.story({
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("combobox", { name: "Languages" }));
		await userEvent.type(await screen.findByRole("combobox", { name: "Search languages" }), "xyz");
		await expect(await screen.findByText("No matches.")).toBeVisible();
		await expect(screen.queryAllByRole("option")).toHaveLength(0);
	},
});

/** Clear is the next tab stop after the trigger; Enter empties the choice and returns focus. */
export const ClearFromTheKeyboard = meta.story({
	tags: ["!dev", "!autodocs"],
	play: async ({ canvas, userEvent }) => {
		const trigger = canvas.getByRole("combobox", { name: "Languages" });
		await userEvent.tab();
		await expect(trigger).toHaveFocus();
		await userEvent.tab();
		await expect(canvas.getByRole("button", { name: "Clear languages" })).toHaveFocus();
		await userEvent.keyboard("{Enter}");
		await expect(trigger).toHaveTextContent(/^Languages$/u);
		await expect(trigger).toHaveFocus();
		await expect(canvas.queryByRole("button", { name: "Clear languages" })).toBeNull();
	},
});

export const DarkMode = meta.story({
	...Default.input,
	tags: ["!dev", "!autodocs"],
	globals: { theme: "dark" },
});

function RemoteLanguages({ status }: { status: "loading" | "error" }) {
	return (
		<Select items={[]} status={status} filter={false}>
			<SelectTrigger aria-label="Languages">Choose language</SelectTrigger>
			<SelectContent aria-label="Languages">
				<SelectInput aria-label="Search languages" placeholder="Search…" />
				<SelectList aria-label="Language options" />
				<SelectStatus>
					{({ loading }) =>
						loading ? "Loading languages…" : "Could not load languages. Try again later."
					}
				</SelectStatus>
			</SelectContent>
		</Select>
	);
}

/** A search in progress has no final result count. */
export const Loading = meta.story({
	render: () => <RemoteLanguages status="loading" />,
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("combobox", { name: "Languages" }));
		await expect(await screen.findByRole("listbox", { name: "Language options" })).toHaveAttribute(
			"aria-busy",
			"true",
		);
		await expect(await screen.findByText("Loading languages…")).toBeVisible();
	},
});

/** A failed request explains why the list is empty. Escape restores the opener. */
export const ErrorState = meta.story({
	name: "Error",
	render: () => <RemoteLanguages status="error" />,
	play: async ({ canvas, userEvent }) => {
		const trigger = canvas.getByRole("combobox", { name: "Languages" });
		await userEvent.click(trigger);
		await expect(
			await screen.findByText("Could not load languages. Try again later."),
		).toBeVisible();
		await expect(screen.getByRole("listbox", { name: "Language options" })).not.toHaveAttribute(
			"aria-busy",
		);
		await userEvent.keyboard("{Escape}");
		await waitFor(async () => expect(trigger).toHaveFocus());
	},
});

/** Clearing a controlled single choice sends null. Picking a language restores the clear button. */
export const ClearSingleChoice = meta.story({
	render: (args) => (
		<Stateful<Language | null> initial="de">
			{(value, setValue) => (
				<Select items={LANGUAGES} value={value} onValueChange={setValue}>
					<div className="flex items-center gap-1">
						<SelectTrigger aria-label="Language">
							<SelectValue placeholder="Choose a language" />
						</SelectTrigger>
						<SelectClear aria-label="Clear language" />
					</div>
					<SelectContent aria-label="Language">
						<SelectInput {...args} />
						<SelectEmpty>No matches.</SelectEmpty>
						<SelectList aria-label="Language options">
							{LANGUAGES.map(({ value: code, label }) => (
								<SelectItem key={code} value={code}>
									{label}
								</SelectItem>
							))}
						</SelectList>
					</SelectContent>
				</Select>
			)}
		</Stateful>
	),
	play: async ({ canvas, userEvent }) => {
		const trigger = canvas.getByRole("combobox", { name: "Language" });
		await expect(trigger).toHaveTextContent("Deutsch");
		await userEvent.click(canvas.getByRole("button", { name: "Clear language" }));
		await expect(trigger).toHaveTextContent("Choose a language");
		await expect(trigger).toHaveFocus();
		await userEvent.click(trigger);
		await userEvent.click(await screen.findByRole("option", { name: "English" }));
		await expect(trigger).toHaveTextContent("English");
		await expect(canvas.getByRole("button", { name: "Clear language" })).toBeVisible();
	},
});
