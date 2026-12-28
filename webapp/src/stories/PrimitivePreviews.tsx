import {
	LayersIcon,
	AlignLeftIcon,
	AlignCenterIcon,
	AlignRightIcon,
	RotateCcwIcon,
} from "lucide-react";
import { useState } from "react";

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
import { ToggleGroup, ToggleGroupItem } from "@/components/ui/toggle-group";
import { Toolbar, ToolbarButton, ToolbarSeparator } from "@/components/ui/toolbar";
import { Tree, treeFromPaths } from "@/components/ui/tree";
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

function FormatText() {
	const [alignment, setAlignment] = useState(["start"]);
	return (
		<div className="grid w-full justify-items-center gap-3">
			<Toolbar aria-label="Paragraph">
				<ToggleGroup
					aria-label="Text alignment"
					value={alignment}
					onValueChange={(next, details) => {
						if (next.length === 0) {
							details.cancel();
							return;
						}
						setAlignment(next);
					}}
					size="icon-sm"
					spacing={1}
				>
					<ToggleGroupItem value="start" aria-label="Align to start">
						<AlignLeftIcon className="rtl:-scale-x-100" aria-hidden />
					</ToggleGroupItem>
					<ToggleGroupItem value="center" aria-label="Center">
						<AlignCenterIcon aria-hidden />
					</ToggleGroupItem>
					<ToggleGroupItem value="end" aria-label="Align to end">
						<AlignRightIcon className="rtl:-scale-x-100" aria-hidden />
					</ToggleGroupItem>
				</ToggleGroup>
				<ToolbarSeparator />
				<ToolbarButton aria-label="Reset alignment" onClick={() => setAlignment(["start"])}>
					<RotateCcwIcon aria-hidden />
				</ToolbarButton>
			</Toolbar>
			<p
				className="w-full data-[align=center]:text-center data-[align=end]:text-end"
				data-align={alignment[0]}
			>
				Draft summary
			</p>
		</div>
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
	Toolbar: <FormatText />,
	...controlPreviews,
	...navigationPreviews,
	...precisionPreviews,
	...dataPreviews,
	Tree: (
		<Tree
			aria-label="Draft files"
			items={treeFromPaths(["src/app.ts", "src/app.test.ts", "README.md"])}
			defaultExpanded={["src"]}
			className="w-full"
		/>
	),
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
