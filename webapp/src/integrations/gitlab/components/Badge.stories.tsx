import { cn } from "cn";
import preview from "#.storybook/preview";
import * as icon from "@/integrations/gitlab/foundations/glyphs";
import { Badge } from "./Badge";
import { state } from "./states";
import tone from "./State.module.css";
import css from "@/integrations/gitlab/foundations/Colors.module.css";

/** Pair a short status with its meaning. */
const meta = preview.meta({
	parameters: { layout: "padded" },
	render: () => (
		<div className={cn(css.base, css.row)}>
			{[
				state("Protected", icon.Lock),
				state("Confidential", icon.EyeSlash, tone.warning),
				state("Verified", icon.StatusSuccessOutline, tone.success),
			].map((value) => (
				<Badge key={value.label} value={value} register="native" />
			))}
		</div>
	),
});
export const Default = meta.story();
export const Phone = meta.story({
	globals: { viewport: { value: "reflow" }, theme: "dark" },
});
