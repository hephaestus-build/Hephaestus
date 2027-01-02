import { Link, type LinkOptions } from "@tanstack/react-router";
import { matchSegments } from "@ui-sdk/core/text-match";
import { SearchIcon } from "lucide-react";
import { useState } from "react";

import {
	Autocomplete,
	AutocompleteContent,
	AutocompleteEmpty,
	AutocompleteInput,
	AutocompleteItem,
	AutocompleteList,
} from "@/components/ui/autocomplete";
import { InputGroup, InputGroupAddon } from "@/components/ui/input-group";
import type { SettingId, SettingsSectionId } from "@/domain/navigation/settings-pages";

import {
	findMatch,
	findSettings,
	type SearchableSetting,
	type SettingsResult,
} from "./find-settings";
import { SECTION_ICONS } from "./section-icons";

export interface SettingsSearchProps {
	/** The settings that this account has. Search finds no others. */
	available: readonly SearchableSetting[];
	/** Where a section opens, or one setting in it. */
	linkTo: (section: SettingsSectionId, setting?: SettingId) => LinkOptions;
}

/**
 * Finds a setting by its name or by the words that people use for it. The results lie over the list of
 * sections, so nothing behind them changes until the person chooses one.
 */
export function SettingsSearch({ available, linkTo }: SettingsSearchProps) {
	const [query, setQuery] = useState("");
	const [open, setOpen] = useState(false);
	const [field, setField] = useState<HTMLElement | null>(null);
	const results = findSettings(query, available);
	return (
		<Autocomplete
			value={query}
			onValueChange={(next, details) => {
				if (details.reason === "item-press") {
					// The field is for the next search, not for the name of this result.
					details.cancel();
				} else {
					setQuery(next);
				}
			}}
			open={open && query.trim() !== ""}
			onOpenChange={(next, { reason }) => {
				setOpen(next);
				// Another window can hold the word that the person looks for.
				if (!next && reason !== "window-blur") {
					setQuery("");
				}
			}}
			filter={false}
			autoHighlight
		>
			<InputGroup ref={setField} variant="quiet">
				<InputGroupAddon>
					<SearchIcon aria-hidden />
				</InputGroupAddon>
				<AutocompleteInput
					variant="grouped"
					type="search"
					aria-label="Search settings"
					placeholder="Search"
				/>
			</InputGroup>
			<AutocompleteContent anchor={field} className="md:w-72">
				<AutocompleteList>
					{results.map((result) => (
						<Result key={result.value} result={result} query={query} linkTo={linkTo} />
					))}
				</AutocompleteList>
				<AutocompleteEmpty>No settings match “{query.trim()}”</AutocompleteEmpty>
			</AutocompleteContent>
		</Autocomplete>
	);
}

function Result({
	result,
	query,
	linkTo,
}: { result: SettingsResult; query: string } & Pick<SettingsSearchProps, "linkTo">) {
	const Icon = SECTION_ICONS[result.section];
	return (
		<AutocompleteItem
			value={result.value}
			label={result.label}
			render={<Link {...linkTo(result.section, result.setting)} />}
		>
			<Icon aria-hidden className="self-start text-muted-foreground" />
			<span className="grid min-w-0">
				<span className="truncate">
					<Marked text={result.label} query={query} />
				</span>
				{result.detail !== undefined && (
					<span className="truncate text-xs text-muted-foreground">
						{/* The section's own name is where the setting is, not what matched. */}
						{result.detail}
						{result.keyword !== undefined && (
							<>
								{" · "}
								<Marked text={result.keyword} query={query} />
							</>
						)}
					</span>
				)}
			</span>
		</AutocompleteItem>
	);
}

/** The text with the letters that the person typed in the accent. */
function Marked({ text, query }: { text: string; query: string }) {
	const match = findMatch(text, query);
	return matchSegments(text, match === undefined ? [] : [match]).map((segment, index) =>
		segment.match ? (
			<mark key={index} className="bg-transparent font-medium text-highlight">
				{segment.text}
			</mark>
		) : (
			segment.text
		),
	);
}
