import {
	DatePicker,
	DatePickerClear,
	DatePickerContent,
	DatePickerField,
	DatePickerHint,
	DatePickerInput,
	DatePickerTrigger,
} from "@/components/ui/date-picker";
import { Field, FieldDescription, FieldLabel } from "@/components/ui/field";
import {
	OtpInput,
	OtpInputGroup,
	OtpInputSeparator,
	OtpInputSlot,
} from "@/components/ui/otp-input";
import {
	Slider,
	SliderControl,
	SliderIndicator,
	SliderThumb,
	SliderTrack,
	SliderValue,
} from "@/components/ui/slider";
import { TimeInput } from "@/components/ui/time-input";

const clockHour = (hour: number) => `${String(hour).padStart(2, "0")}:00`;

export const precisionPreviews = {
	Slider: (
		<div className="grid w-full gap-3">
			<Field>
				<Slider
					defaultValue={110}
					min={80}
					max={160}
					step={5}
					format={{ style: "unit", unit: "percent" }}
					locale="en-GB"
				>
					<div className="flex items-baseline gap-3">
						<FieldLabel>Text size</FieldLabel>
						<SliderValue />
					</div>
					<SliderControl>
						<SliderTrack>
							<SliderIndicator />
							<SliderThumb />
						</SliderTrack>
					</SliderControl>
				</Slider>
			</Field>
			<Field>
				<Slider defaultValue={[9, 17]} max={24} minStepsBetweenThumbs={1} format={clockHour}>
					<div className="flex items-baseline gap-3">
						<FieldLabel>Working hours</FieldLabel>
						<SliderValue />
					</div>
					<SliderControl>
						<SliderTrack>
							<SliderIndicator />
							<SliderThumb index={0} aria-label="Start of the day" />
							<SliderThumb index={1} aria-label="End of the day" />
						</SliderTrack>
					</SliderControl>
				</Slider>
			</Field>
		</div>
	),
	"Time Input": (
		<Field>
			<FieldLabel>Weekly summary</FieldLabel>
			<TimeInput defaultValue="09:30" locale="en-US" />
			<FieldDescription>Your local time.</FieldDescription>
		</Field>
	),
	"Date Picker": (
		<Field>
			<FieldLabel>Due date</FieldLabel>
			<DatePicker defaultValue="2026-07-16" today="2026-07-15">
				<DatePickerField>
					<DatePickerInput />
					<DatePickerClear />
					<DatePickerTrigger />
				</DatePickerField>
				<DatePickerHint />
				<DatePickerContent />
			</DatePicker>
		</Field>
	),
	"OTP Input": (
		<Field>
			<FieldLabel>Verification code</FieldLabel>
			<OtpInput defaultValue="482">
				<OtpInputGroup>
					<OtpInputSlot index={0} />
					<OtpInputSlot index={1} />
					<OtpInputSlot index={2} />
				</OtpInputGroup>
				<OtpInputSeparator />
				<OtpInputGroup>
					<OtpInputSlot index={3} />
					<OtpInputSlot index={4} />
					<OtpInputSlot index={5} />
				</OtpInputGroup>
			</OtpInput>
			<FieldDescription>Paste the whole code or type it.</FieldDescription>
		</Field>
	),
};
