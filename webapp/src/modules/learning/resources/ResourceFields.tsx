import { type ReactElement, useState } from "react";
import type { LearningContent, LearningPlace, LearningSource } from "@/api/types.gen";

import {
	Field,
	FieldContent,
	FieldDescription,
	FieldError,
	FieldLabel,
	FieldLegend,
	FieldSet,
} from "@/components/ui/field";
import { InlineLink } from "@/components/ui/inline-link";
import { Input } from "@/components/ui/input";
import { RadioGroup, RadioGroupItem } from "@/components/ui/radio-group";
import { hasText } from "@/lib/text";

import { MAX_WEB_ADDRESS_LENGTH } from "@/modules/learning/entry/entry-limits";
import { entryFieldId, type EntryFieldsProps } from "@/modules/learning/entry/entry-text";
import { SOURCE_WORDS } from "@/modules/learning/entry/text-facts";

/** How the app addresses work, from its routes. */
export interface PlaceAddresses {
	/** The place that an address of this workspace opens, or null for every other address. */
	placeOf: (address: string) => LearningPlace | null;
	addressOf: (place: LearningPlace) => string;
	/** A link without content to the work. */
	placeLink: (place: LearningPlace) => ReactElement;
}

export interface ResourceFieldsProps extends EntryFieldsProps {
	/** Left out where no work can be named, as in the catalog of the instance. */
	places?: PlaceAddresses;
}

const SOURCES = [
	{ source: "PAGE", hint: "You write it below." },
	{ source: "WEB", hint: "A link to another site. Members open it there." },
	{
		source: "ITEM",
		hint: "An issue, a change, a document or a message. Only those who can open it see it.",
	},
] as const satisfies readonly { source: LearningSource; hint: string }[];

type SourceText = Pick<LearningContent, "page" | "pictures" | "webAddress" | "place">;
const NOTHING: SourceText = { page: null, pictures: [], webAddress: null, place: null };

/** Where the words of a guide, an example or a case are: in a page, on the web, or in work that the team did. */
export function ResourceFields({ id, value, onChange, errors, places }: ResourceFieldsProps) {
	// A text holds the words of one source. What another source held comes back when the admin returns to it.
	const [left, setLeft] = useState<Partial<Record<LearningSource, SourceText>>>({});
	const source = value.source ?? "PAGE";
	const choose = (next: LearningSource) => {
		const { page, pictures, webAddress, place } = value;
		setLeft({ ...left, [source]: { page, pictures, webAddress, place } });
		onChange({ ...value, ...NOTHING, ...left[next], source: next });
	};
	return (
		<>
			<FieldSet>
				<FieldLegend variant="label">Where is the text?</FieldLegend>
				<RadioGroup value={source} onValueChange={choose}>
					{SOURCES.filter((option) => option.source !== "ITEM" || places !== undefined).map(
						(option) => {
							const optionId = `${entryFieldId(id, "source")}-${option.source}`;
							return (
								<Field key={option.source} orientation="horizontal">
									<RadioGroupItem id={optionId} value={option.source} />
									<FieldContent>
										<FieldLabel htmlFor={optionId}>{SOURCE_WORDS[option.source]}</FieldLabel>
										<FieldDescription>{option.hint}</FieldDescription>
									</FieldContent>
								</Field>
							);
						},
					)}
				</RadioGroup>
			</FieldSet>
			{source === "WEB" && (
				<Field invalid={hasText(errors.webAddress)}>
					<FieldLabel>Web address</FieldLabel>
					<Input
						id={entryFieldId(id, "webAddress")}
						ref={(control) => control?.setCustomValidity(errors.webAddress ?? "")}
						type="url"
						inputMode="url"
						placeholder="https://"
						value={value.webAddress ?? ""}
						onChange={(event) => {
							const address = event.target.value.trim();
							onChange({ ...value, webAddress: address === "" ? null : address });
						}}
						maxLength={MAX_WEB_ADDRESS_LENGTH}
						autoComplete="off"
					/>
					{hasText(errors.webAddress) && <FieldError match>{errors.webAddress}</FieldError>}
				</Field>
			)}
			{source === "ITEM" && places !== undefined && (
				<PlaceField id={id} value={value} onChange={onChange} error={errors.place} {...places} />
			)}
		</>
	);
}

const samePlace = (one: LearningPlace | null, other: LearningPlace | null) =>
	one?.itemId === other?.itemId &&
	one?.partType === other?.partType &&
	one?.partKey === other?.partKey;

function PlaceField({
	id,
	value,
	onChange,
	error,
	placeOf,
	addressOf,
	placeLink,
}: Omit<EntryFieldsProps, "errors"> & PlaceAddresses & { error: string | undefined }) {
	const { place } = value;
	const [typed, setTyped] = useState("");
	// The admin's own spelling of the address stands while it names the place of the text.
	const address = place !== null && !samePlace(placeOf(typed), place) ? addressOf(place) : typed;
	return (
		<Field invalid={hasText(error)}>
			<FieldLabel>Address of the work in Hephaestus</FieldLabel>
			<Input
				id={entryFieldId(id, "place")}
				ref={(control) => control?.setCustomValidity(error ?? "")}
				type="url"
				inputMode="url"
				value={address}
				onChange={(event) => {
					setTyped(event.target.value);
					onChange({ ...value, place: placeOf(event.target.value) });
				}}
				autoComplete="off"
			/>
			<FieldDescription>
				Open the work in Hephaestus, then copy its address.{" "}
				{place !== null && <InlineLink render={placeLink(place)}>Open this work</InlineLink>}
			</FieldDescription>
			<FieldDescription>
				Everybody in the workspace reads the name and the summary, also without access to the work.
			</FieldDescription>
			{hasText(error) && <FieldError match>{error}</FieldError>}
		</Field>
	);
}
