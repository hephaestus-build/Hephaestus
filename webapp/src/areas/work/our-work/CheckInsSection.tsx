import { type ReactNode, useId, useState } from "react";

import { QueryErrorAlert } from "@/components/common/QueryErrorAlert";
import { Alert, AlertDescription, AlertRegion, AlertTitle } from "@/components/ui/alert";
import {
	AlertDialog,
	AlertDialogAction,
	AlertDialogCancel,
	AlertDialogContent,
	AlertDialogDescription,
	AlertDialogFooter,
	AlertDialogHeader,
	AlertDialogTitle,
} from "@/components/ui/alert-dialog";
import { Badge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import { Checkbox } from "@/components/ui/checkbox";
import { Field, FieldContent, FieldGroup, FieldLabel } from "@/components/ui/field";
import { Input } from "@/components/ui/input";
import {
	Item,
	ItemActions,
	ItemContent,
	ItemDescription,
	ItemGroup,
	ItemTitle,
} from "@/components/ui/item";
import {
	Select,
	SelectContent,
	SelectItem,
	SelectTrigger,
	SelectValue,
} from "@/components/ui/select";
import { Skeleton } from "@/components/ui/skeleton";
import { formatZonedDayTime } from "@/lib/dates";

import { TimeZoneCombobox } from "@/areas/accounts/settings/TimeZoneCombobox";

/** An agreed weekly check-in. `state` and `weekday` are open codes. */
export interface CheckIn {
	id: string;
	/** `ACTIVE`, `PAUSED` or `STOPPED`. Stopped is final. */
	state: string;
	aboutGoal: boolean;
	/** `MONDAY` … `SUNDAY`. */
	weekday: string;
	/** `HH:mm`, in `timeZone`. */
	localTime: string;
	timeZone: string;
	/**
	 * The next occurrence, as the server computes it: it keeps the local time, and a local time that
	 * does not exist that day moves to the next valid minute. Absent while paused or stopped.
	 */
	nextOccurrenceAt?: Date;
	revision: number;
}

/** When a check-in comes. */
export interface CheckInSchedule {
	/** `MONDAY` … `SUNDAY`. */
	weekday: string;
	/** `HH:mm`, in `timeZone`. */
	localTime: string;
	timeZone: string;
}

export interface CheckInDraft extends CheckInSchedule {
	aboutGoal: boolean;
}

/**
 * Why the last write did not apply. `stale` and `unavailable` come with the current list; `stopped`
 * refuses any change to a stopped check-in, its schedule included; `no-goal` refuses a new check-in
 * that follows up a goal the person no longer keeps.
 */
export type CheckInProblem =
	| { kind: "stale" }
	| { kind: "stopped" }
	| { kind: "unavailable" }
	| { kind: "no-goal" }
	| { kind: "failed"; error: unknown };

export type CheckInsSectionState =
	| { status: "loading" }
	| { status: "error"; error: unknown; pending: boolean; onRetry: () => void }
	| {
			status: "ready";
			/** Newest first. */
			checkIns: readonly CheckIn[];
			/** The check-in whose change is still out, or `new` while one is created. */
			pendingId?: string;
			problem?: CheckInProblem;
			/** The person has an account goal, so a check-in can follow it up. */
			hasGoal: boolean;
			/** The zone a new check-in starts in: the browser's. */
			defaultTimeZone: string;
			zones: readonly string[];
			onCreate: (draft: CheckInDraft) => void;
			onChangeState: (checkIn: CheckIn, state: "ACTIVE" | "PAUSED" | "STOPPED") => void;
			/** Moves an active or paused check-in to a new schedule; it keeps its id and history. */
			onEditSchedule: (checkIn: CheckIn, schedule: CheckInSchedule) => void;
	  };

export interface CheckInsSectionProps {
	state: CheckInsSectionState;
}

const WEEKDAYS = [
	{ value: "MONDAY", label: "Monday" },
	{ value: "TUESDAY", label: "Tuesday" },
	{ value: "WEDNESDAY", label: "Wednesday" },
	{ value: "THURSDAY", label: "Thursday" },
	{ value: "FRIDAY", label: "Friday" },
	{ value: "SATURDAY", label: "Saturday" },
	{ value: "SUNDAY", label: "Sunday" },
];

/** When a check-in comes, such as "Every Monday at 09:00 (Europe/Berlin)". */
function cadenceText({ weekday, localTime, timeZone }: CheckIn): string {
	const day = WEEKDAYS.find(({ value }) => value === weekday)?.label ?? "week";
	return `Every ${day} at ${localTime} (${timeZone})`;
}

const STATE_LABEL: Record<string, string> = {
	ACTIVE: "Active",
	PAUSED: "Paused",
	STOPPED: "Stopped",
};

/**
 * No release sends a due check-in yet, so the form and each saved check-in say so. Remove it with the
 * release that sends them.
 */
const SENDING_NOT_AVAILABLE = "Hephaestus saves your check-ins. Sending them is not available yet.";

const PROBLEM_TEXT: Record<
	Exclude<CheckInProblem["kind"], "failed">,
	{ title: string; text: string }
> = {
	stale: {
		title: "This check-in changed somewhere else",
		text: "This is the current check-in. Make your change again.",
	},
	stopped: {
		title: "This check-in is stopped",
		text: "A stopped check-in cannot change, and its schedule cannot either. Add a new check-in to start again.",
	},
	unavailable: {
		title: "This check-in is no longer available",
		text: "It does not show here any more.",
	},
	"no-goal": {
		title: "You have no goal to check in on",
		text: "Save a goal first, or set up the check-in without it.",
	},
};

/**
 * The person's agreed check-ins: a short weekly message from Hephaestus at a time they chose. Pause
 * has its reverse, Resume. Edit moves the schedule in place. Stop is final, so it asks first, and a
 * new check-in is its reverse.
 */
export function CheckInsSection({ state }: CheckInsSectionProps) {
	const id = useId();
	return (
		<section className="space-y-4" aria-labelledby={`${id}-heading`}>
			<div className="space-y-1">
				<h2 id={`${id}-heading`} className="text-xl font-semibold">
					Check-ins
				</h2>
				<p className="text-sm text-muted-foreground">
					A check-in is a day and time each week that you choose for a short message from
					Hephaestus. Only you see it. While Hephaestus is paused in your contact settings,
					check-ins are skipped.
				</p>
			</div>
			{state.status === "loading" && (
				<div className="space-y-3" aria-hidden>
					<Skeleton className="h-16 w-full" />
					<Skeleton className="h-8 w-48" />
				</div>
			)}
			{state.status === "error" && (
				<QueryErrorAlert
					title="We could not load your check-ins"
					error={state.error}
					pending={state.pending}
					onRetry={state.onRetry}
				/>
			)}
			{state.status === "ready" && <CheckInsBody id={id} state={state} />}
		</section>
	);
}

type Ready = Extract<CheckInsSectionState, { status: "ready" }>;

function CheckInsBody({ id, state }: { id: string; state: Ready }) {
	const { problem } = state;
	return (
		<div className="space-y-6">
			{problem?.kind === "failed" && (
				<QueryErrorAlert title="Your change was not saved" error={problem.error} />
			)}
			<AlertRegion>
				{problem !== undefined && problem.kind !== "failed" && (
					<Alert>
						<AlertTitle>{PROBLEM_TEXT[problem.kind].title}</AlertTitle>
						<AlertDescription>{PROBLEM_TEXT[problem.kind].text}</AlertDescription>
					</Alert>
				)}
			</AlertRegion>
			{state.checkIns.length === 0 ? (
				<p className="text-sm text-muted-foreground">You have no check-ins.</p>
			) : (
				<ItemGroup aria-label="Your check-ins">
					{state.checkIns.map((checkIn) => (
						<CheckInRow
							key={checkIn.id}
							checkIn={checkIn}
							busy={state.pendingId !== undefined}
							zones={state.zones}
							onChangeState={state.onChangeState}
							onEditSchedule={state.onEditSchedule}
						/>
					))}
				</ItemGroup>
			)}
			<NewCheckInForm id={`${id}-new`} state={state} />
		</div>
	);
}

function CheckInRow({
	checkIn,
	busy,
	zones,
	onChangeState,
	onEditSchedule,
}: {
	checkIn: CheckIn;
	busy: boolean;
	zones: readonly string[];
	onChangeState: Ready["onChangeState"];
	onEditSchedule: Ready["onEditSchedule"];
}) {
	const id = useId();
	const [confirmingStop, setConfirmingStop] = useState(false);
	// The editor belongs to the revision it opened on: a saved or a reloaded check-in closes it, and a
	// failed save keeps the person's input.
	const [editingRevision, setEditingRevision] = useState<number>();
	const editable = checkIn.state === "ACTIVE" || checkIn.state === "PAUSED";
	const editing = editable && editingRevision === checkIn.revision;
	const when = cadenceText(checkIn);
	const stopped = checkIn.state === "STOPPED";
	let detail = "Stopped. Add a new check-in to start again.";
	if (checkIn.state === "PAUSED") {
		detail = "Paused. Resume it to make it active again.";
	} else if (checkIn.nextOccurrenceAt !== undefined) {
		detail = `Next: ${formatZonedDayTime(checkIn.nextOccurrenceAt, checkIn.timeZone)}`;
	} else if (!stopped) {
		detail = "";
	}
	return (
		<Item variant="outline" role="listitem">
			<ItemContent>
				<ItemTitle>
					{when}
					<Badge variant="muted">{STATE_LABEL[checkIn.state] ?? "Unknown state"}</Badge>
					{checkIn.aboutGoal && <Badge variant="muted">About your goal</Badge>}
				</ItemTitle>
				{detail !== "" && <ItemDescription>{detail}</ItemDescription>}
				{editable && <ItemDescription>{SENDING_NOT_AVAILABLE}</ItemDescription>}
				{editing && (
					<ScheduleForm
						id={`${id}-edit`}
						title="Change the schedule"
						initial={checkIn}
						zones={zones}
						disabled={busy}
						submitLabel="Save schedule"
						onSubmit={(schedule) => onEditSchedule(checkIn, schedule)}
						onCancel={() => setEditingRevision(undefined)}
					/>
				)}
			</ItemContent>
			{editable && !editing && (
				<ItemActions>
					<Button
						variant="outline"
						size="sm"
						disabled={busy}
						onClick={() => setEditingRevision(checkIn.revision)}
					>
						Edit
					</Button>
					{checkIn.state === "PAUSED" ? (
						<Button
							variant="outline"
							size="sm"
							disabled={busy}
							onClick={() => onChangeState(checkIn, "ACTIVE")}
						>
							Resume
						</Button>
					) : (
						<Button
							variant="outline"
							size="sm"
							disabled={busy}
							onClick={() => onChangeState(checkIn, "PAUSED")}
						>
							Pause
						</Button>
					)}
					<Button
						variant="destructive-outline"
						size="sm"
						disabled={busy}
						onClick={() => setConfirmingStop(true)}
					>
						Stop
					</Button>
				</ItemActions>
			)}
			<AlertDialog open={confirmingStop} onOpenChange={setConfirmingStop}>
				<AlertDialogContent>
					<AlertDialogHeader>
						<AlertDialogTitle>Stop this check-in?</AlertDialogTitle>
						<AlertDialogDescription>
							{when}. Stopping ends this check-in, and you cannot resume it. To start again, add a
							new check-in.
						</AlertDialogDescription>
					</AlertDialogHeader>
					<AlertDialogFooter>
						<AlertDialogCancel>Keep it</AlertDialogCancel>
						<AlertDialogAction
							variant="destructive"
							onClick={() => {
								onChangeState(checkIn, "STOPPED");
								setConfirmingStop(false);
							}}
						>
							Stop check-in
						</AlertDialogAction>
					</AlertDialogFooter>
				</AlertDialogContent>
			</AlertDialog>
		</Item>
	);
}

function NewCheckInForm({ id, state }: { id: string; state: Ready }) {
	const [aboutGoal, setAboutGoal] = useState(false);
	const creating = state.pendingId === "new";
	return (
		<ScheduleForm
			id={id}
			title="New check-in"
			initial={{ weekday: "MONDAY", localTime: "09:00", timeZone: state.defaultTimeZone }}
			zones={state.zones}
			disabled={creating}
			submitLabel="Add check-in"
			onSubmit={(schedule) =>
				state.onCreate({ ...schedule, aboutGoal: state.hasGoal && aboutGoal })
			}
		>
			{state.hasGoal && (
				<Field orientation="horizontal">
					<Checkbox checked={aboutGoal} disabled={creating} onCheckedChange={setAboutGoal} />
					<FieldLabel>Follow up on your goal</FieldLabel>
				</Field>
			)}
			<p className="text-sm text-muted-foreground">{SENDING_NOT_AVAILABLE}</p>
		</ScheduleForm>
	);
}

interface ScheduleFormProps {
	id: string;
	title: string;
	initial: CheckInSchedule;
	zones: readonly string[];
	disabled: boolean;
	submitLabel: string;
	onSubmit: (schedule: CheckInSchedule) => void;
	/** Closes an edit without a change. */
	onCancel?: () => void;
	/** Fields after the schedule. */
	children?: ReactNode;
}

/** A day, a time and a time zone: a new check-in's, or the new schedule of one. */
function ScheduleForm({
	id,
	title,
	initial,
	zones,
	disabled,
	submitLabel,
	onSubmit,
	onCancel,
	children,
}: ScheduleFormProps) {
	const [weekday, setWeekday] = useState(initial.weekday);
	const [localTime, setLocalTime] = useState(initial.localTime);
	const [timeZone, setTimeZone] = useState(initial.timeZone);
	const weekdays = WEEKDAYS.some(({ value }) => value === weekday)
		? WEEKDAYS
		: [...WEEKDAYS, { value: weekday, label: "Another day" }];
	return (
		<form
			aria-labelledby={`${id}-heading`}
			className="space-y-4"
			onSubmit={(event) => {
				event.preventDefault();
				onSubmit({ weekday, localTime, timeZone });
			}}
		>
			<h3 id={`${id}-heading`} className="text-sm font-medium">
				{title}
			</h3>
			<FieldGroup>
				<Field orientation="responsive">
					<FieldContent>
						<FieldLabel id={`${id}-weekday-label`}>Day</FieldLabel>
					</FieldContent>
					<Select items={weekdays} value={weekday} disabled={disabled} onValueChange={setWeekday}>
						<SelectTrigger id={`${id}-weekday`} className="w-full @md/field-group:w-56">
							<SelectValue />
						</SelectTrigger>
						<SelectContent aria-labelledby={`${id}-weekday-label`}>
							{weekdays.map((day) => (
								<SelectItem key={day.value} value={day.value}>
									{day.label}
								</SelectItem>
							))}
						</SelectContent>
					</Select>
				</Field>
				<Field orientation="responsive">
					<FieldContent>
						<FieldLabel>Time</FieldLabel>
					</FieldContent>
					<Input
						type="time"
						required
						value={localTime}
						disabled={disabled}
						onChange={(event) => setLocalTime(event.target.value)}
						className="w-full @md/field-group:w-56"
					/>
				</Field>
				<Field orientation="responsive">
					<FieldContent>
						<FieldLabel htmlFor={`${id}-zone`}>Time zone</FieldLabel>
					</FieldContent>
					<TimeZoneCombobox
						id={`${id}-zone`}
						value={timeZone}
						zones={zones}
						disabled={disabled}
						onChange={setTimeZone}
					/>
				</Field>
				{children}
			</FieldGroup>
			<div className="flex flex-wrap gap-2">
				<Button type="submit" variant="outline" disabled={disabled}>
					{submitLabel}
				</Button>
				{onCancel !== undefined && (
					<Button type="button" variant="quiet" onClick={onCancel}>
						Cancel
					</Button>
				)}
			</div>
		</form>
	);
}
