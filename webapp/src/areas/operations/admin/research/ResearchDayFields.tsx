import { Checkbox } from "@/components/ui/checkbox";
import { DateInput } from "@/components/ui/date-input";
import {
	Field,
	FieldContent,
	FieldDescription,
	FieldError,
	FieldLabel,
} from "@/components/ui/field";
import { hasText } from "@/lib/text";

/** Days as typed: ISO calendar days, empty until every part of the day holds a number. */
export interface TypedResearchDays {
	firstDay: string;
	lastDay: string;
	/** The period has no first day: it holds every day through the last one. */
	firstDayUnknown: boolean;
}

export const NO_DAYS: TypedResearchDays = { firstDay: "", lastDay: "", firstDayUnknown: false };

/** A complete period as ISO calendar days. Without a first day it holds every day through the last. */
export interface ResearchDayRange {
	firstDay?: string;
	lastDay: string;
}

/** The period that these days name, or nothing while a day is missing. */
export function completeRange({
	firstDay,
	lastDay,
	firstDayUnknown,
}: TypedResearchDays): ResearchDayRange | undefined {
	if (!hasText(lastDay)) {
		return undefined;
	}
	if (firstDayUnknown) {
		return { lastDay };
	}
	return hasText(firstDay) ? { firstDay, lastDay } : undefined;
}

export function isReversed({ firstDay, lastDay, firstDayUnknown }: TypedResearchDays): boolean {
	return !firstDayUnknown && hasText(firstDay) && hasText(lastDay) && lastDay < firstDay;
}

/** The server refuses a request that names a day before 1970. */
export function startsBefore1970({
	firstDay,
	lastDay,
	firstDayUnknown,
}: TypedResearchDays): boolean {
	const earliest = firstDayUnknown || !hasText(firstDay) ? lastDay : firstDay;
	return hasText(earliest) && earliest < "1970-01-01";
}

/**
 * The first and the last UTC day of one period, with the last one included. A period without a first
 * day is a choice of its own, so an empty first day still counts as missing.
 */
export function ResearchDayFields({
	value,
	onChange,
	error,
	submitted = false,
	unknownFirstDayMeans,
}: {
	value: TypedResearchDays;
	onChange: (value: TypedResearchDays) => void;
	/** Why the days are refused as typed. */
	error?: string;
	/** The reader tried to submit, so a day that is not complete says so. */
	submitted?: boolean;
	/** What a period without a first day does. Leave it out where the period must have a first day. */
	unknownFirstDayMeans?: string;
}) {
	const missingFirstDay = submitted && !hasText(value.firstDay);
	const lastDayError =
		submitted && !hasText(value.lastDay) ? "Enter the last day as a full date." : error;

	return (
		<>
			{unknownFirstDayMeans !== undefined && (
				<Field orientation="horizontal">
					<Checkbox
						checked={value.firstDayUnknown}
						onCheckedChange={(firstDayUnknown) => onChange({ ...value, firstDayUnknown })}
					/>
					<FieldContent>
						<FieldLabel>I do not know the first day</FieldLabel>
						<FieldDescription>{unknownFirstDayMeans}</FieldDescription>
					</FieldContent>
				</Field>
			)}
			{!value.firstDayUnknown && (
				<Field invalid={missingFirstDay}>
					<FieldLabel>First day (UTC)</FieldLabel>
					<DateInput
						required
						value={value.firstDay || null}
						onValueChange={(day) => onChange({ ...value, firstDay: day ?? "" })}
					/>
					{missingFirstDay && <FieldError match>Enter the first day as a full date.</FieldError>}
				</Field>
			)}
			<Field invalid={lastDayError !== undefined}>
				<FieldLabel>Last day (UTC)</FieldLabel>
				<DateInput
					required
					value={value.lastDay || null}
					onValueChange={(day) => onChange({ ...value, lastDay: day ?? "" })}
				/>
				{lastDayError !== undefined && <FieldError match>{lastDayError}</FieldError>}
			</Field>
		</>
	);
}
