import {
	ArrowLeftIcon,
	ArrowRightIcon,
	BoldIcon,
	BookmarkIcon,
	CheckIcon,
	ItalicIcon,
	PlusIcon,
	SearchIcon,
	Undo2Icon,
} from "lucide-react";
import { useId, useState } from "react";

import { Button } from "@/components/ui/button";
import { ButtonGroup, ButtonGroupText } from "@/components/ui/button-group";
import { Calendar, CalendarMonth, CalendarNavigation } from "@/components/ui/calendar";
import { Checkbox } from "@/components/ui/checkbox";
import { DateInput } from "@/components/ui/date-input";
import { Field, FieldDescription, FieldError, FieldLabel } from "@/components/ui/field";
import { Input } from "@/components/ui/input";
import {
	InputGroup,
	InputGroupAddon,
	InputGroupClear,
	InputGroupInput,
} from "@/components/ui/input-group";
import { Label } from "@/components/ui/label";
import { Listbox, ListboxItem } from "@/components/ui/listbox";
import { NumberInput, NumberInputControl } from "@/components/ui/number-input";
import {
	PasswordInput,
	PasswordInputControl,
	PasswordInputToggle,
} from "@/components/ui/password-input";
import { RadioGroup, RadioGroupItem } from "@/components/ui/radio-group";
import { SegmentedControl, SegmentedControlItem } from "@/components/ui/segmented-control";
import {
	Select,
	SelectContent,
	SelectItem,
	SelectTrigger,
	SelectValue,
} from "@/components/ui/select";
import { SelectEmpty, SelectInput, SelectList } from "@/components/ui/select-search";
import { Switch } from "@/components/ui/switch";
import { Textarea } from "@/components/ui/textarea";
import { Toggle } from "@/components/ui/toggle";
import { ToggleGroup, ToggleGroupItem } from "@/components/ui/toggle-group";

function LabeledChoice() {
	const id = useId();
	return (
		<div className="flex items-center gap-2">
			<Checkbox id={id} />
			<Label htmlFor={id}>Include drafts</Label>
		</div>
	);
}

function ReviewScope() {
	const changed = useId();
	const all = useId();
	return (
		<div>
			<RadioGroup aria-label="Review scope" defaultValue="changed">
				<div className="flex items-center gap-2">
					<RadioGroupItem value="changed" id={changed} />
					<Label htmlFor={changed}>Changed files</Label>
				</div>
				<div className="flex items-center gap-2">
					<RadioGroupItem value="all" id={all} />
					<Label htmlFor={all}>All files</Label>
				</div>
			</RadioGroup>
		</div>
	);
}

function SaveDraft() {
	const [saved, setSaved] = useState(false);
	return (
		<Button onClick={() => setSaved(!saved)}>
			{saved ? <Undo2Icon aria-hidden /> : <PlusIcon aria-hidden />}
			{saved ? "Undo save" : "Save draft"}
		</Button>
	);
}

function History() {
	const [revision, setRevision] = useState(2);
	return (
		<ButtonGroup aria-label="Draft history">
			<Button
				variant="outline"
				aria-label="Previous revision"
				size="icon"
				disabled={revision === 1}
				focusableWhenDisabled
				onClick={() => setRevision(revision - 1)}
			>
				<ArrowLeftIcon aria-hidden className="rtl:rotate-180" />
			</Button>
			<ButtonGroupText aria-live="polite">Version {revision}</ButtonGroupText>
			<Button
				variant="outline"
				aria-label="Next revision"
				size="icon"
				disabled={revision === 3}
				focusableWhenDisabled
				onClick={() => setRevision(revision + 1)}
			>
				<ArrowRightIcon aria-hidden className="rtl:rotate-180" />
			</Button>
		</ButtonGroup>
	);
}

function ProjectName() {
	const [name, setName] = useState("Atlas");
	const invalid = name.trim().length < 3;
	return (
		<Field invalid={invalid}>
			<FieldLabel>Project name</FieldLabel>
			<Input value={name} onValueChange={setName} />
			{invalid ? (
				<FieldError match>Enter at least 3 characters.</FieldError>
			) : (
				<FieldDescription>Use at least 3 characters.</FieldDescription>
			)}
		</Field>
	);
}

const languages = ["Deutsch", "English", "Español", "Français", "Italiano", "Português"].map(
	(label) => ({ label, value: label }),
);

function Language({ search = false }: { search?: boolean }) {
	const options = languages.map(({ value, label }) => (
		<SelectItem key={value} value={value}>
			{label}
		</SelectItem>
	));
	const name = search ? "Translation language" : "Default language";
	return (
		<Select items={languages} defaultValue={search ? "Español" : "English"}>
			<SelectTrigger aria-label={name} className="w-full">
				<SelectValue />
			</SelectTrigger>
			<SelectContent aria-label={name}>
				{search ? (
					<>
						<SelectInput aria-label="Search languages" placeholder="Find a language" />
						<SelectEmpty>No matching language.</SelectEmpty>
						<SelectList aria-label="Languages">{options}</SelectList>
					</>
				) : (
					options
				)}
			</SelectContent>
		</Select>
	);
}

function Repositories() {
	const [selected, setSelected] = useState(["Web app", "Server"]);
	return (
		<Listbox
			aria-label="Included repositories"
			value={selected}
			onValueChange={setSelected}
			className="w-full"
		>
			{["Web app", "Extension", "Server"].map((name) => (
				<ListboxItem key={name} value={name}>
					<span className="flex-1">{name}</span>
					{selected.includes(name) && <CheckIcon aria-hidden />}
				</ListboxItem>
			))}
		</Listbox>
	);
}

export const controlPreviews = {
	Button: <SaveDraft />,
	"Button Group": <History />,
	Toggle: (
		<Toggle variant="outline">
			<BookmarkIcon aria-hidden />
			Bookmark
		</Toggle>
	),
	"Toggle Group": (
		<ToggleGroup aria-label="Text formatting" variant="outline" multiple defaultValue={["bold"]}>
			<ToggleGroupItem value="bold" aria-label="Bold">
				<BoldIcon aria-hidden />
			</ToggleGroupItem>
			<ToggleGroupItem value="italic" aria-label="Italic">
				<ItalicIcon aria-hidden />
			</ToggleGroupItem>
		</ToggleGroup>
	),
	Field: <ProjectName />,
	Label: <LabeledChoice />,
	Input: <Input aria-label="Workspace name" defaultValue="Design studio" />,
	"Input Group": (
		<InputGroup aria-label="Repository search">
			<InputGroupAddon>
				<SearchIcon aria-hidden />
			</InputGroupAddon>
			<InputGroupInput
				type="search"
				aria-label="Find a repository"
				defaultValue="webapp"
				placeholder="Find a repository"
			/>
			<InputGroupClear aria-label="Clear repository search" />
		</InputGroup>
	),
	Textarea: (
		<Textarea
			aria-label="Note for the team"
			defaultValue="I split the change into two smaller steps."
		/>
	),
	"Number Input": (
		<Field>
			<FieldLabel>Days to include</FieldLabel>
			<NumberInput defaultValue={7} min={1} max={90}>
				<NumberInputControl />
			</NumberInput>
		</Field>
	),
	"Password Input": (
		<Field>
			<FieldLabel>Sample token</FieldLabel>
			<PasswordInput autoComplete="off" defaultValue="demo-only">
				<PasswordInputControl />
				<PasswordInputToggle aria-label="Show sample token" />
			</PasswordInput>
		</Field>
	),
	"Date Input": (
		<Field>
			<FieldLabel>Start date</FieldLabel>
			<DateInput defaultValue="2026-07-14" locale="en-GB" />
		</Field>
	),
	Calendar: (
		<Calendar
			mode="range"
			defaultValue={["2026-07-13", "2026-07-17"]}
			today="2026-07-15"
			className="w-full max-w-56"
		>
			<CalendarNavigation />
			<CalendarMonth />
		</Calendar>
	),
	Checkbox: (
		<div className="grid gap-3">
			<Field orientation="horizontal">
				<Checkbox defaultChecked />
				<FieldLabel>Pull requests</FieldLabel>
			</Field>
			<Field orientation="horizontal">
				<Checkbox />
				<FieldLabel>Issues</FieldLabel>
			</Field>
		</div>
	),
	"Radio Group": <ReviewScope />,
	Switch: (
		<div>
			<Field orientation="horizontal">
				<Switch defaultChecked />
				<FieldLabel>Weekly summary</FieldLabel>
			</Field>
		</div>
	),
	"Segmented Control": (
		<SegmentedControl aria-label="Time range" defaultValue="week">
			<SegmentedControlItem value="day">Day</SegmentedControlItem>
			<SegmentedControlItem value="week">Week</SegmentedControlItem>
			<SegmentedControlItem value="month">Month</SegmentedControlItem>
		</SegmentedControl>
	),
	Select: <Language />,
	"Select Search": <Language search />,
	Listbox: <Repositories />,
};
