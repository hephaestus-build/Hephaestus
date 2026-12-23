import { useId, useState } from "react";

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

/**
 * Why the last write did not apply. `stale` and `unavailable` come with the current list; `stopped`
 * refuses any change to a stopped check-in, its schedule included.
 */
export type CheckInProblem =
	| { kind: "stale" }
	| { kind: "stopped" }
	| { kind: "unavailable" }
	| { kind: "failed"; error: unknown };

export type CheckInsSectionState =
	| { status: "loading" }
	| { status: "error"; error: unknown; pending: boolean; onRetry: () => void }
	| {
			status: "ready";
			/** Newest first. */
			checkIns: readonly CheckIn[];
			/** The check-in whose change is still out. */
			pendingId?: string;
			problem?: CheckInProblem;
			zones: readonly string[];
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
 * No release sends a due check-in yet, so each saved check-in says so. Remove it with the release that
 * sends them.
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
		text: "A stopped check-in cannot change, and its schedule cannot either.",
	},
	unavailable: {
		title: "This check-in is no longer available",
		text: "It does not show here any more.",
	},
};

/**
 * The check-ins that the person saved: a short weekly message from Hephaestus at a time they chose.
 * Pause has its reverse, Resume. Edit moves the schedule in place. Stop is final, so it asks first.
 * No release sends a check-in yet, so the section offers no new one, and without a saved one it does
 * not show, also while the list loads.
 */
export function CheckInsSection({ state }: CheckInsSectionProps) {
	const id = useId();
	if (state.status === "loading") {
		return null;
	}
	// The last check-in can be gone while the reason a change did not apply still has to show.
	if (state.status === "ready" && state.checkIns.length === 0 && state.problem === undefined) {
		return null;
	}
	return (
		<section className="space-y-4" aria-labelledby={`${id}-heading`}>
			<div className="space-y-1">
				<h2 id={`${id}-heading`} className="text-xl font-semibold">
					Check-ins
				</h2>
				<p className="text-sm text-muted-foreground">
					A check-in is a day and time each week that you chose for a short message from Hephaestus.
					Only you see it. You cannot add a new check-in until Hephaestus can send them.
				</p>
			</div>
			{state.status === "error" && (
				<QueryErrorAlert
					title="We could not load your check-ins"
					error={state.error}
					pending={state.pending}
					onRetry={state.onRetry}
				/>
			)}
			{state.status === "ready" && <CheckInsBody state={state} />}
		</section>
	);
}

type Ready = Extract<CheckInsSectionState, { status: "ready" }>;

function CheckInsBody({ state }: { state: Ready }) {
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
			{state.checkIns.length > 0 && (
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
	let detail = "Stopped. You cannot start it again.";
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
						initial={checkIn}
						zones={zones}
						disabled={busy}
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
							{when}. Stopping ends this check-in. You cannot resume it, and you cannot add a new
							one yet.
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

interface ScheduleFormProps {
	id: string;
	initial: CheckInSchedule;
	zones: readonly string[];
	disabled: boolean;
	onSubmit: (schedule: CheckInSchedule) => void;
	/** Closes an edit without a change. */
	onCancel: () => void;
}

/** The day, the time and the time zone that a saved check-in moves to. */
function ScheduleForm({ id, initial, zones, disabled, onSubmit, onCancel }: ScheduleFormProps) {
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
				Change the schedule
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
			</FieldGroup>
			<div className="flex flex-wrap gap-2">
				<Button type="submit" variant="outline" disabled={disabled}>
					Save schedule
				</Button>
				<Button type="button" variant="quiet" onClick={onCancel}>
					Cancel
				</Button>
			</div>
		</form>
	);
}
