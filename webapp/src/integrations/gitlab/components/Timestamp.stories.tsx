import preview from "#.storybook/preview";
import { Timestamp } from "@/integrations/gitlab/components/Timestamp";
import * as x from "@/integrations/gitlab/foundations/fixtures";
import css from "@/integrations/gitlab/foundations/Colors.module.css";

const timestampExample = () => (
	<span className={css.base}>
		<Timestamp at={x.evidence.facts.at} />
	</span>
);

// Display an observed time in the reader’s time zone.
const meta = preview.meta({ parameters: { layout: "padded" } });
export const Default = meta.story({ render: () => timestampExample() });
export const Phone = meta.story({
	globals: { viewport: { value: "reflow" }, theme: "dark" },
	render: () => timestampExample(),
});
