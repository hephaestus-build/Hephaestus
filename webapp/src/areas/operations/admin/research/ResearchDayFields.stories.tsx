import { fn } from "storybook/test";
import preview from "#.storybook/preview";
import { FieldGroup } from "@/components/ui/field";

import { ResearchDayFields } from "./ResearchDayFields";

const meta = preview.meta({
	component: ResearchDayFields,
	parameters: { layout: "centered" },
	tags: ["autodocs"],
	args: {
		value: { firstDay: "2026-06-01", lastDay: "2026-06-07", firstDayUnknown: false },
		onChange: fn(),
	},
	decorators: [
		(Story) => (
			<FieldGroup className="w-80">
				<Story />
			</FieldGroup>
		),
	],
});

export const Default = meta.story();

export const Refused = meta.story({
	args: {
		value: { firstDay: "2026-06-07", lastDay: "2026-06-01", firstDayUnknown: false },
		error: "The last day cannot come before the first day.",
	},
});

export const UnknownFirstDay = meta.story({
	args: {
		value: { firstDay: "", lastDay: "2026-06-07", firstDayUnknown: true },
		unknownFirstDayMeans: "Every day through the last day stays reserved.",
	},
});
