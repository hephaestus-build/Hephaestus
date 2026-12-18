import { expect, screen, waitFor } from "storybook/test";
import preview from "#.storybook/preview";

import { Select, SelectContent, SelectItem, SelectTrigger } from "@/components/ui/select";
import { SelectClear, SelectEmpty, SelectInput, SelectList } from "@/components/ui/select-search";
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
	subcomponents: { SelectList, SelectEmpty, SelectClear },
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
	globals: { theme: "dark" },
});
