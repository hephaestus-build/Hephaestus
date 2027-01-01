import { LayersIcon } from "lucide-react";

import {
	Accordion,
	AccordionContent,
	AccordionItem,
	AccordionTrigger,
} from "@/components/ui/accordion";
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
import { Button } from "@/components/ui/button";
import { Field, FieldDescription, FieldLabel } from "@/components/ui/field";
import {
	Popover,
	PopoverTrigger,
	PopoverContent,
	PopoverTitle,
	PopoverDescription,
} from "@/components/ui/popover";
import { Waterfall } from "@/components/ui/waterfall";

import { controlPreviews } from "./ControlPreviews";
import { dataPreviews } from "./DataPreviews";
import { navigationPreviews } from "./NavigationPreviews";
import { precisionPreviews } from "./PrecisionPreviews";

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

export const previews = {
	Waterfall: (
		<Waterfall
			aria-label="Build trace"
			defaultExpanded={["build"]}
			defaultValue="test"
			items={[
				{
					value: "build",
					label: "Build",
					start: 0,
					duration: 830,
					children: [
						{ value: "compile", label: "Compile", start: 0, duration: 290 },
						{ value: "test", label: "Test", start: 295, duration: 510 },
						{ value: "lint", label: "Lint", start: 17, duration: 360 },
					],
				},
			]}
		/>
	),
	Autocomplete: <TargetBranch />,
	...controlPreviews,
	...navigationPreviews,
	...precisionPreviews,
	...dataPreviews,
	Accordion: (
		<Accordion aria-label="Review questions">
			<AccordionItem value="why">
				<AccordionTrigger headingLevel={4}>Why split a change?</AccordionTrigger>
				<AccordionContent>Each part is easier to explain and test.</AccordionContent>
			</AccordionItem>
			<AccordionItem value="how">
				<AccordionTrigger headingLevel={4}>Where do I start?</AccordionTrigger>
				<AccordionContent>Separate the rename from the change in behavior.</AccordionContent>
			</AccordionItem>
		</Accordion>
	),
	"Popup Motion": (
		<Popover>
			<PopoverTrigger render={<Button size="sm" variant="outline" />}>
				<LayersIcon aria-hidden />
				Try the transition
			</PopoverTrigger>
			<PopoverContent>
				<PopoverTitle>From the trigger</PopoverTitle>
				<PopoverDescription>
					Close with Escape. Open again with Enter to compare the timing.
				</PopoverDescription>
			</PopoverContent>
		</Popover>
	),
};
