import {
	LayersIcon,
	UploadIcon,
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
import { Button } from "@/components/ui/button";
import { FileInput, FileInputTrigger, FileInputDropzone } from "@/components/ui/file-input";
import {
	Popover,
	PopoverTrigger,
	PopoverContent,
	PopoverTitle,
	PopoverDescription,
} from "@/components/ui/popover";
import { Rating } from "@/components/ui/rating";
import {
	Stepper,
	StepperList,
	StepperItem,
	StepperTrigger,
	StepperPanel,
} from "@/components/ui/stepper";
import { ToggleGroup, ToggleGroupItem } from "@/components/ui/toggle-group";
import { Toolbar, ToolbarButton, ToolbarSeparator } from "@/components/ui/toolbar";
import { Tree, treeFromPaths } from "@/components/ui/tree";
import { Waterfall } from "@/components/ui/waterfall";

import { controlPreviews } from "./ControlPreviews";
import { dataPreviews } from "./DataPreviews";
import { navigationPreviews } from "./NavigationPreviews";
import { precisionPreviews } from "./PrecisionPreviews";
import { searchPreviews } from "./SearchPreviews";
import { visualPreviews } from "./VisualPreviews";

function ChooseImage() {
	const [error, setError] = useState(false);
	return (
		<FileInput
			accept="image/*"
			onReject={() => setError(true)}
			onValueChange={() => setError(false)}
		>
			{({ value }) => (
				<FileInputDropzone>
					<FileInputTrigger>
						<UploadIcon aria-hidden />
						Choose image
					</FileInputTrigger>
					<span
						aria-live="polite"
						className="min-w-0 text-center wrap-anywhere text-muted-foreground"
					>
						{error ? "Choose an image file." : (value[0]?.name ?? "Or drop an image here")}
					</span>
				</FileInputDropzone>
			)}
		</FileInput>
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
	Toolbar: <FormatText />,
	Rating: (
		<div className="text-center">
			<p className="text-sm font-medium">Was this guide useful?</p>
			<Rating aria-label="Guide usefulness" defaultValue={3} deselectable />
		</div>
	),
	Stepper: (
		<Stepper className="w-full" aria-label="Practice plan">
			<StepperList>
				<StepperItem value="goal">
					<StepperTrigger>Goal</StepperTrigger>
				</StepperItem>
				<StepperItem value="example">
					<StepperTrigger>Example</StepperTrigger>
				</StepperItem>
				<StepperItem value="review">
					<StepperTrigger>Review</StepperTrigger>
				</StepperItem>
			</StepperList>
			<StepperPanel value="goal">Name one skill to practice.</StepperPanel>
			<StepperPanel value="example">Choose a change to try it on.</StepperPanel>
			<StepperPanel value="review">Check the plan before you share it.</StepperPanel>
		</Stepper>
	),
	...searchPreviews,
	...controlPreviews,
	...navigationPreviews,
	...precisionPreviews,
	...visualPreviews,
	...dataPreviews,
	"File Input": <ChooseImage />,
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
