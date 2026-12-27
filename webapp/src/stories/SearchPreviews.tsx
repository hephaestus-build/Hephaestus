import { FileIcon, UserIcon } from "lucide-react";

import {
	Autocomplete,
	AutocompleteClear,
	AutocompleteContent,
	AutocompleteControl,
	AutocompleteEmpty,
	AutocompleteInput,
	AutocompleteItem,
	AutocompleteList,
} from "@/components/ui/autocomplete";
import {
	Combobox,
	ComboboxChip,
	ComboboxChips,
	ComboboxChipsInput,
	ComboboxClear,
	ComboboxContent,
	ComboboxControl,
	ComboboxEmpty,
	ComboboxItem,
	ComboboxList,
	ComboboxValue,
} from "@/components/ui/combobox";
import { Field, FieldDescription, FieldLabel } from "@/components/ui/field";
import {
	TokenInput,
	TokenInputEditor,
	TokenInputSuggestionEmpty,
	TokenInputSuggestionList,
	TokenInputSuggestions,
	TokenInputToken,
} from "@/components/ui/token-input";

const branches = ["main", "release/2026.1", "release/2026.2", "feature/search-preview"];

function TargetBranch() {
	return (
		<Field>
			<FieldLabel>Target branch</FieldLabel>
			<Autocomplete>
				<AutocompleteControl>
					<AutocompleteInput placeholder="For example, release" />
					<AutocompleteClear aria-label="Clear target branch" />
				</AutocompleteControl>
				<AutocompleteContent>
					<AutocompleteList>
						{branches.map((branch) => (
							<AutocompleteItem key={branch} value={branch} />
						))}
					</AutocompleteList>
					<AutocompleteEmpty>No matching branch. You can use this name.</AutocompleteEmpty>
				</AutocompleteContent>
			</Autocomplete>
			<FieldDescription>Choose a branch or enter another name.</FieldDescription>
		</Field>
	);
}

const languages = ["Deutsch", "English", "Español", "Français", "Italiano", "Português"];

function Languages() {
	return (
		<Field>
			<FieldLabel>Languages</FieldLabel>
			<Combobox items={languages} multiple defaultValue={["Español"]}>
				<ComboboxControl>
					<ComboboxChips>
						<ComboboxValue>
							{({ labels }) =>
								labels.map((language) => (
									<ComboboxChip key={language} value={language} label={language} />
								))
							}
						</ComboboxValue>
						<ComboboxChipsInput placeholder="Add a language…" />
					</ComboboxChips>
					<ComboboxClear aria-label="Clear languages" />
				</ComboboxControl>
				<ComboboxContent>
					<ComboboxList>
						{languages.map((language) => (
							<ComboboxItem key={language} value={language} label={language} />
						))}
					</ComboboxList>
					<ComboboxEmpty>No languages match.</ComboboxEmpty>
				</ComboboxContent>
			</Combobox>
		</Field>
	);
}

const people = [
	{ value: "hollis", label: "Hollis Grant" },
	{ value: "ines", label: "Inès Moreau" },
	{ value: "kofi", label: "Kofi Mensah" },
];

function Message() {
	return (
		<Field>
			<FieldLabel>Message</FieldLabel>
			<TokenInput
				defaultValue={[
					"Compare ",
					{ id: "file", type: "file", value: "src/routes.ts", label: "routes.ts" },
					" with ",
					{ id: "person", type: "person", value: "ines", label: "Inès Moreau" },
					" ",
				]}
				renderToken={({ type }) => (
					<TokenInputToken
						icon={type === "file" ? <FileIcon aria-hidden /> : <UserIcon aria-hidden />}
					/>
				)}
			>
				<TokenInputEditor placeholder="Type @ to mention a person…" />
				<TokenInputSuggestions triggers={[{ char: "@", type: "person", items: people }]}>
					<TokenInputSuggestionList />
					<TokenInputSuggestionEmpty>No people match.</TokenInputSuggestionEmpty>
				</TokenInputSuggestions>
			</TokenInput>
			<FieldDescription>Type @ to mention a person.</FieldDescription>
		</Field>
	);
}

export const searchPreviews = {
	Autocomplete: <TargetBranch />,
	Combobox: <Languages />,
	"Token Input": <Message />,
};
